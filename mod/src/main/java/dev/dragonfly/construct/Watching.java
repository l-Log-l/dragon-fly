package dev.dragonfly.construct;

import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.LandPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.RoomsPayload;
import dev.dragonfly.net.VanishPayload;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

/** Кто какие конструкции видит и что ему о них послать. Чанки шлёт сама игра, здесь — только появление и движение. */
final class Watching {
	/** На столько блоков дальше, чем появилась, конструкция исчезает: на границе она не мигает. */
	private static final double SLACK = 16;

	/** Столько тиков после посадки игрок ещё хранит её чанки: его игра покажет новые блоки мира не сразу, а до тех пор показывает её. */
	private static final int FAREWELL = 40;

	/** Конструкция стала блоками мира. */
	private static final class Landed {
		private final LandPayload message;
		/** Кто её видел и какие её чанки у него есть. */
		private final Map<ServerGamePacketListenerImpl, LongOpenHashSet> watchers = new HashMap<>();
		private int left = FAREWELL;

		private Landed(LandPayload message) {
			this.message = message;
		}
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final List<Landed> landed = new ArrayList<>();
	private int step;

	Watching(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Движок сделал шаг: рассказывает тем, кто видит конструкции, где они теперь. */
	void tell() {
		step++;
		for (ServerConstruct construct : constructs.all()) {
			if (!construct.refitted.isEmpty()) {
				if (!construct.watchers.isEmpty()) {
					List<RoomsPayload> message = RoomsPayload.of(construct, construct.refitted, false);
					construct.watchers.keySet().forEach(player -> message.forEach(part -> ServerPlayNetworking.send(player, part)));
				}
				construct.refitted = LongSets.EMPTY_SET;
			}
		}
		for (ServerPlayer player : level.players()) {
			List<MotionPayload.Motion> motions = new ArrayList<>();
			for (ServerConstruct construct : constructs.all()) {
				if (construct.moved && construct.watchers.containsKey(player)) {
					motions.add(new MotionPayload.Motion(construct.id, construct.frame().pose(), construct.velocity(), construct.spin(), construct.rooms().fills()));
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
		landed.forEach(this::farewell);
		landed.removeIf(one -> one.left == 0);
		for (ServerConstruct construct : constructs.all()) {
			construct.watchers.keySet().removeIf(player -> player.level() != level || player.isRemoved() || player.hasDisconnected());
			if (construct.embodied()) {
				Shadow shadow = new Shadow(construct.frame(), construct.box());
				for (ServerPlayer player : level.players()) {
					watch(construct, shadow, player);
				}
				construct.from = 0;
			}
		}
	}

	/** Первым делом говорит, что она села: новые блоки мира игроки к этому мигу уже получили. */
	private void farewell(Landed one) {
		boolean first = one.left == FAREWELL, last = --one.left == 0;
		one.watchers.forEach((connection, given) -> {
			if (connection.player.hasDisconnected() || connection.player.level() != level) {
				return;
			}
			if (first) {
				ServerPlayNetworking.send(connection.player, one.message);
			}
			if (last) {
				drop(connection.player, given);
			}
		});
	}

	/** Достаёт ли досюда взгляд игрока; {@code margin} — на сколько блоков дальше обычного. */
	boolean sees(ServerPlayer player, Shadow shadow, double margin) {
		return shadow.distance(player.getX(), player.getZ()) <= Math.min(player.requestedViewDistance(), level.getServer().getPlayerList().getViewDistance()) * 16 + margin;
	}

	private void watch(ServerConstruct construct, Shadow shadow, ServerPlayer player) {
		LongOpenHashSet given = construct.watchers.get(player);
		boolean watches = given != null;
		boolean sees = sees(player, shadow, watches ? SLACK : 0) && ServerPlayNetworking.canSend(player, AppearPayload.TYPE);
		if (sees && !watches) {
			given = new LongOpenHashSet();
			construct.watchers.put(player, given);
			ServerPlayNetworking.send(player, new AppearPayload(construct.id, construct.plot, step, construct.columns().size(), construct.frame().pose(), construct.from));
			if (!construct.rooms().cells().isEmpty()) {
				RoomsPayload.of(construct, construct.rooms().cells().keySet(), true).forEach(part -> ServerPlayNetworking.send(player, part));
			}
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
		drop(player, given);
		ServerPlayNetworking.send(player, new VanishPayload(construct.id));
	}

	private static void drop(ServerPlayer player, LongSet given) {
		for (long column : given) {
			player.connection.chunkSender.dropChunk(player, new ChunkPos(column));
		}
	}

	/** Конструкция стала блоками мира. Прощаться с ней рано: этих блоков у игроков ещё нет. */
	void land(ServerConstruct construct, Placement goal) {
		Landed one = new Landed(new LandPayload(construct.id, goal.turn(), new BlockPos(goal.to())));
		construct.watchers.forEach((player, given) -> {
			// что ещё в очереди, уже пустое
			given.removeIf(column -> {
				boolean waits = player.connection.chunkSender.isPending(column);
				if (waits) {
					player.connection.chunkSender.dropChunk(player, new ChunkPos(column));
				}
				return waits;
			});
			one.watchers.put(player.connection, given);
		});
		landed.add(one);
		construct.watchers.clear();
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
