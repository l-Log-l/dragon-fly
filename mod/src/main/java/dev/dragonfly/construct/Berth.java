package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.entity.Ride;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Койка игрока: на каком корабле он был, когда его записывали на диск, в какой позе тот стоял и где в мире — он сам. Пока игрока нет,
 * корабль может уйти куда угодно, а место на нём остаётся. Остальное в файле игрока — как у самой игры: пропадёт корабль или мод, и он
 * появится там же, где вышел.
 */
public record Berth(UUID ship, Pose pose, Vec3 at, float yaw) {
	public static final String KEY = "dragonfly:berth";
	public static final Codec<Berth> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("ship").forGetter(Berth::ship),
			Ledger.POSE.fieldOf("pose").forGetter(Berth::pose),
			Vec3.CODEC.fieldOf("at").forGetter(Berth::at),
			Codec.FLOAT.fieldOf("yaw").forGetter(Berth::yaw)
	).apply(i, Berth::new));

	/** Игрок, только что поднятый с диска: его койка нужна, пока он не встал на корабль. */
	public interface Holder {
		@Nullable Berth dragonfly$berth();

		void dragonfly$berth(@Nullable Berth berth);
	}

	/** {@code null} — игрок не на корабле. */
	public static @Nullable Berth of(ServerPlayer player) {
		return Ride.host(player) instanceof ServerConstruct ship ? new Berth(ship.uuid, ship.frame().pose(), player.position(), player.getYRot()) : null;
	}

	/** Где это место, когда корабль стоит так. */
	public Vec3 at(Frame ship) {
		return Ride.moved(at, Frame.of(pose), ship);
	}

	/** Игрок появляется в мире: если его корабль цел — на корабле. */
	public static void board(ServerPlayer player) {
		Berth berth = ((Holder) player).dragonfly$berth();
		ServerConstructs constructs = ServerConstructs.of(player.level());
		ServerConstruct ship = berth == null ? null : constructs.summon(berth.ship, true);
		if (ship == null) {
			((Holder) player).dragonfly$berth(null);
			return;
		}
		Vec3 at = Ride.moved(player, berth.at, Frame.of(berth.pose), ship.frame());
		player.snapTo(at.x, at.y, at.z, berth.yaw + Frame.of(berth.pose).yawTo(ship.frame()), player.getXRot());
		constructs.walking().join(player, ship);
	}

	/** Транспорт, на котором игрок сидел, поднимается с диска вместе с ним и там же, где они были. */
	public static void board(ServerPlayer player, Entity vehicle) {
		Berth berth = ((Holder) player).dragonfly$berth();
		ServerConstruct ship = berth == null ? null : ServerConstructs.of(player.level()).summon(berth.ship, true);
		if (ship != null) {
			Ride.shift(vehicle, Frame.of(berth.pose), ship.frame());
			vehicle.setOldPosAndRot();
		}
	}
}
