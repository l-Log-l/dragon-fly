package dev.dragonfly.construct;

import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.VanishPayload;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/** Кто какие конструкции видит и что ему о них послать. Чанки шлёт сама игра, здесь — только появление и движение. */
final class Watching {
	/** На столько блоков дальше, чем появилась, конструкция исчезает: на границе она не мигает. */
	private static final double SLACK = 16;

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private int step;

	Watching(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Движок сделал шаг: рассказывает тем, кто видит конструкции, где они теперь. */
	void tell() {
		step++;
		for (ServerPlayer player : level.players()) {
			List<MotionPayload.Motion> motions = new ArrayList<>();
			for (ServerConstruct construct : constructs.all()) {
				if (construct.moved && construct.watchers.containsKey(player)) {
					motions.add(new MotionPayload.Motion(construct.id, construct.frame().pose(), construct.velocity(), construct.spin()));
				}
			}
			if (!motions.isEmpty()) {
				ServerPlayNetworking.send(player, new MotionPayload(step, motions));
			}
		}
		constructs.all().forEach(construct -> construct.moved = false);
	}

	/** Кто кого увидел и кто кого потерял из виду. */
	void tick() {
		for (ServerConstruct construct : constructs.all()) {
			construct.watchers.keySet().removeIf(player -> player.level() != level || player.isRemoved() || player.hasDisconnected());
			if (construct.embodied()) {
				for (ServerPlayer player : level.players()) {
					watch(construct, player);
				}
				construct.from = 0;
			}
		}
	}

	/** Достаёт ли до этой коробки мира взгляд игрока; {@code margin} — на сколько блоков дальше обычного. */
	boolean sees(ServerPlayer player, AABB box, double margin) {
		double far = Math.min(player.requestedViewDistance(), level.getServer().getPlayerList().getViewDistance()) * 16 + margin;
		double dx = player.getX() - Mth.clamp(player.getX(), box.minX, box.maxX), dz = player.getZ() - Mth.clamp(player.getZ(), box.minZ, box.maxZ);
		return dx * dx + dz * dz <= far * far;
	}

	private void watch(ServerConstruct construct, ServerPlayer player) {
		LongOpenHashSet given = construct.watchers.get(player);
		boolean watches = given != null;
		boolean sees = sees(player, construct.bounds(), watches ? SLACK : 0) && ServerPlayNetworking.canSend(player, AppearPayload.TYPE);
		if (sees && !watches) {
			given = new LongOpenHashSet();
			construct.watchers.put(player, given);
			ServerPlayNetworking.send(player, new AppearPayload(construct.id, construct.plot, step, construct.columns().size(), construct.frame().pose(), construct.from));
			if (Ride.host(player) == construct) {
				constructs.tellRide(player, player, false);
			}
			// тех, кто на ней, игрок мог увидеть раньше неё самой
			for (Entity entity : constructs.walking().riders()) {
				if (Ride.host(entity) == construct && PlayerLookup.tracking(entity).contains(player)) {
					constructs.tellRide(entity, player, true);
				}
			}
		} else if (watches && !sees) {
			construct.watchers.remove(player);
			forget(construct, player, given);
			return;
		}
		if (sees && given.size() < construct.columns().size()) {
			give(construct, player, given);
		}
	}

	/** Отдаёт на отправку чанки, которых у игрока ещё нет: конструкция только что появилась или выросла. */
	private void give(ServerConstruct construct, ServerPlayer player, LongOpenHashSet given) {
		boolean now = constructs.sudden(construct);
		for (long column : construct.columns()) {
			LevelChunk chunk = construct.chunk(ChunkPos.getX(column), ChunkPos.getZ(column));
			if (chunk != null && given.add(column)) {
				if (now) {
					// на прежнем месте этих блоков у игрока уже нет, поэтому очередь чанков не для них
					PlayerChunkSender.sendChunk(player.connection, level, chunk);
				} else {
					player.connection.chunkSender.markChunkPendingToSend(chunk);
				}
			}
		}
	}

	private static void forget(ServerConstruct construct, ServerPlayer player, LongSet given) {
		for (long column : given) {
			player.connection.chunkSender.dropChunk(player, new ChunkPos(column));
		}
		ServerPlayNetworking.send(player, new VanishPayload(construct.id));
	}

	/** Досчитан свет: досылает его тем, кому чанки ушли раньше. */
	void light(ServerConstruct construct) {
		construct.watchers.forEach((player, given) -> given.forEach(column ->
				player.connection.send(new ClientboundLightUpdatePacket(new ChunkPos(column), level.getLightEngine(), null, null))));
	}

	/** Конструкции не стало. */
	void vanish(ServerConstruct construct) {
		construct.watchers.forEach((player, given) -> {
			if (!player.hasDisconnected()) {
				forget(construct, player, given);
			}
		});
		construct.watchers.clear();
	}
}
