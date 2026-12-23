package dev.dragonfly.client;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.StandPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Перед каждым пакетом движения и броска говорит серверу, где игрок на конструкции: в мире у сервера она уже в другом месте. */
public final class Whereabouts {
	private Whereabouts() {
	}

	public static void before(Packet<?> packet) {
		LocalPlayer player = Minecraft.getInstance().player;
		Construct host = player == null ? null : Ride.host(player);
		if (host == null) {
			return;
		}
		Entity rides = player.getRootVehicle();
		Vec3 at;
		if (packet instanceof ServerboundMovePlayerPacket move && (move.hasPosition() || move.hasRotation() && player.isPassenger())) {
			at = new Vec3(move.getX(player.getX()), move.getY(player.getY()), move.getZ(player.getZ()));
			rides = player;
		} else if (packet instanceof ServerboundMoveVehiclePacket move) {
			at = move.position();
		} else if (packet instanceof ServerboundUseItemPacket) {
			at = player.position();
			rides = player;
		} else {
			return;
		}
		if (ClientPlayNetworking.canSend(StandPayload.TYPE)) {
			Frame frame = host.frame();
			Vec3 local = frame.in(at.x, at.y + Figure.core(rides), at.z);
			ClientPlayNetworking.send(new StandPayload(host.id, Pose.of(local.x, local.y, local.z, frame.turn()), (byte) Figure.side(host, rides)));
		}
	}
}
