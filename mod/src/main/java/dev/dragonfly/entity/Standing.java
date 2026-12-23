package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.net.StandPayload;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Игрок на конструкции, взгляд сервера. Клиент видит её там, где она была чуть раньше, поэтому шлёт место на ней, а не в мире;
 * здесь оно становится местом в мире сервера, и дальше ванильные проверки работают как обычно.
 */
public final class Standing {
	/** Насколько часы клиента и сервера могут разойтись, тиков. */
	private static final double LATE = 20;
	/** Поворот меньше этого — погрешность пакета, градусов. */
	private static final float NOISE = 0.01f;

	/** Соединение игрока. */
	public interface Listener {
		/** Где игрок на конструкции. Относится к ближайшему пакету движения. */
		void dragonfly$stand(StandPayload stand);

		/** Игрока или его транспорт перенесла конструкция: отсюда игра теперь отсчитывает его путь. */
		void dragonfly$carried(Frame from, Frame to);
	}

	private Standing() {
	}

	/** @param yaw последний взгляд, о котором сказал клиент */
	public static ServerboundMovePlayerPacket here(ServerPlayer player, ServerboundMovePlayerPacket packet, float yaw, @Nullable StandPayload stand) {
		Construct host = host(player, stand);
		Frame now = now(player, stand), seen = now == null ? null : Frame.of(stand.at());
		if (player.isPassenger() || !packet.hasPosition()) {
			return now == null || !packet.hasRotation() ? packet
					: new ServerboundMovePlayerPacket.Rot(yaw + turn(seen, now), packet.getXRot(0), packet.isOnGround(), packet.horizontalCollision());
		}
		Vec3 at = new Vec3(packet.getX(0), packet.getY(0), packet.getZ(0));
		hold(player, host, stand);
		if (now != null) {
			at = place(player, host, now, seen);
			packet = new ServerboundMovePlayerPacket.PosRot(at.x, at.y, at.z, yaw + turn(seen, now), packet.getXRot(player.getXRot()), packet.isOnGround(),
					packet.horizontalCollision());
		}
		if (cross(player, host, at)) {
			player.connection.resetPosition();
		}
		return packet;
	}

	/** @param crossed транспорт переставлен: отсчитывать путь от нового места */
	public static ServerboundMoveVehiclePacket here(ServerPlayer player, ServerboundMoveVehiclePacket packet, @Nullable StandPayload stand, Runnable crossed) {
		Entity vehicle = player.getRootVehicle();
		if (vehicle == player || vehicle.getControllingPassenger() != player) {
			return packet;
		}
		Construct host = host(player, stand);
		Frame now = now(player, stand);
		hold(vehicle, host, stand);
		if (now != null) {
			Frame seen = Frame.of(stand.at());
			packet = new ServerboundMoveVehiclePacket(place(vehicle, host, now, seen), packet.yRot() + turn(seen, now), packet.xRot(), packet.onGround());
		}
		if (cross(vehicle, host, packet.position())) {
			crossed.run();
		}
		return packet;
	}

	/** Игрок использует предмет и говорит, куда смотрит. */
	public static ServerboundUseItemPacket here(ServerPlayer player, ServerboundUseItemPacket packet, @Nullable StandPayload stand) {
		Frame now = now(player, stand);
		return now == null ? packet : new ServerboundUseItemPacket(packet.getHand(), packet.getSequence(), packet.getYRot() + turn(Frame.of(stand.at()), now), packet.getXRot());
	}

	private static @Nullable Construct host(ServerPlayer player, @Nullable StandPayload stand) {
		return stand == null ? null : Constructs.of(player.level()).get(stand.host());
	}

	/** Где сейчас то, на чём игрок стоял у себя. Конструкция могла уже стать блоками мира, а он об этом ещё не знает. */
	private static @Nullable Frame now(ServerPlayer player, @Nullable StandPayload stand) {
		Construct host = host(player, stand);
		return stand == null || host != null ? host == null ? null : host.frame() : ServerConstructs.of(player.level()).landed(stand.host());
	}

	private static Vec3 place(Entity who, @Nullable Construct host, Frame now, Frame seen) {
		return now.out(seen.x, seen.y, seen.z).add(0, (host == null ? Figure.LIFT : 0) - Figure.core(who), 0);
	}

	/** Стоит он в опрокинутом корабле или лежит, решил движок у него: сервер видит корабль уже в другой позе и мог бы решить иначе. */
	private static void hold(Entity who, @Nullable Construct host, @Nullable StandPayload stand) {
		Ride ride = host == null ? Ride.of(who) : Ride.now(who);
		if (ride != null) {
			ride.spine.body = host == null ? 0 : host.id;
			ride.spine.side = stand == null ? 0 : stand.side();
		}
	}

	private static float turn(Frame seen, Frame now) {
		float turn = seen.yawTo(now);
		return Math.abs(turn) < NOISE ? 0 : turn;
	}

	/**
	 * Перешёл ли он на конструкцию или с неё. Часы разные, поэтому его место в мире сервера при этом прыгает — на столько, сколько
	 * она успела пройти. Дальше этого прыгнуть нельзя.
	 */
	private static boolean cross(Entity who, @Nullable Construct host, Vec3 at) {
		Constructs<?> constructs = Constructs.of(who.level());
		Walking walking = constructs.walking();
		long now = host == null ? 0 : host.id;
		Ride ride = Ride.of(who);
		if (walking == null || (ride == null ? 0 : ride.host) == now) {
			return false;
		}
		ride = Ride.now(who);
		Vec3 was = speed(constructs.get(ride.host), who.position()), next = speed(host, at);
		double most = 1 + LATE * (was.length() + next.length());
		ride.drift = was;
		ride.lands(who, next.y);
		ride.host = now;
		walking.remember(who, ride);
		Vec3 by = at.subtract(who.position());
		if (by.length() > most || !who.level().noCollision(who, who.getBoundingBox().move(by).deflate(1e-3))) {
			return false;
		}
		who.setPos(at.x, at.y, at.z);
		return true;
	}

	/** Блоков за тик. */
	private static Vec3 speed(@Nullable Construct construct, Vec3 at) {
		return construct == null ? Vec3.ZERO : construct.speed(at);
	}
}
