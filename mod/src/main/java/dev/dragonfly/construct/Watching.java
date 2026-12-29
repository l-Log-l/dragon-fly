package dev.dragonfly.construct;

import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.DataPayload;
import dev.dragonfly.net.DuskPayload;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.LandPayload;
import dev.dragonfly.net.LiftPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.RoomsPayload;
import dev.dragonfly.net.VanishPayload;
import dev.dragonfly.net.WavePayload;
import dev.dragonfly.net.WorkPayload;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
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
	/** Кому вести о движении идут каждый тик. Замолчать, не предупредив, нельзя: игрок решит, что они опаздывают. */
	private final Set<ServerPlayer> told = new ReferenceOpenHashSet<>();
	private int step;

	Watching(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Последний шаг движка, о котором уже рассказано. */
	int step() {
		return step;
	}

	/** Движок сделал шаг: рассказывает тем, кто видит конструкции, где они теперь. */
	void tell() {
		step++;
		refit();
		for (ServerPlayer player : level.players()) {
			List<MotionPayload.Motion> motions = new ArrayList<>();
			for (ServerConstruct construct : constructs.all()) {
				if (construct.moved && construct.watchers.containsKey(player)) {
					motions.add(motion(construct));
				}
			}
			if (!motions.isEmpty() || told.contains(player)) {
				ServerPlayNetworking.send(player, new MotionPayload(step, motions));
			}
			if (motions.isEmpty()) {
				told.remove(player);
			} else {
				told.add(player);
			}
		}
		constructs.all().forEach(construct -> construct.moved = false);
		work();
	}

	/** Рассказывает, какие устройства стали работать иначе. */
	private void work() {
		for (ServerConstruct construct : constructs.all()) {
			WorkPayload news = construct.rig.news();
			if (news != null) {
				construct.watchers.keySet().forEach(player -> ServerPlayNetworking.send(player, news));
			}
		}
	}

	/** Рассказывает о корпусах, которые сменились. */
	private void refit() {
		for (ServerConstruct construct : constructs.all()) {
			if (!construct.refitted.isEmpty()) {
				if (!construct.watchers.isEmpty()) {
					List<RoomsPayload> message = RoomsPayload.of(construct, construct.refitted, false);
					construct.watchers.keySet().forEach(player -> message.forEach(part -> ServerPlayNetworking.send(player, part)));
				}
				construct.refitted = LongSets.EMPTY_SET;
			}
		}
	}

	/** Рассказывает, что моды записали на конструкциях за этот тик. */
	private void news() {
		for (ServerConstruct construct : constructs.all()) {
			for (DataPayload news : construct.satchel.news(construct.id)) {
				construct.watchers.keySet().forEach(player -> ServerPlayNetworking.send(player, news));
			}
		}
	}

	private static MotionPayload.Motion motion(ServerConstruct construct) {
		return new MotionPayload.Motion(construct.id, construct.frame().pose(), construct.velocity(), construct.spin(), construct.center(), construct.rooms().fills());
	}

	/**
	 * Здесь ли он ещё. Погибшего игра забывает через секунду, но на экране смерти можно простоять сколько угодно, и всё это время корабли у
	 * него перед глазами: о каждом, которого не стало, ему надо сказать.
	 */
	private boolean gone(ServerPlayer player) {
		boolean dead = player.getRemovalReason() == Entity.RemovalReason.KILLED && player.connection.player == player;
		return player.level() != level || player.hasDisconnected() || player.isRemoved() && !dead;
	}

	/** Игрок уходит: в другое измерение или, погибнув, в новую жизнь. Пока он был мёртв, о блоках ему не говорили, и здесь он всё увидит заново. */
	void left(ServerPlayer player) {
		for (ServerConstruct construct : constructs.all()) {
			LongOpenHashSet given = construct.watchers.remove(player);
			if (given != null) {
				forget(construct, player, given);
			}
		}
		told.remove(player);
	}

	/** Движок шага не делал: мир замер, и никто не движется. */
	void still() {
		told.removeIf(this::gone);
		told.forEach(player -> ServerPlayNetworking.send(player, new MotionPayload(step, List.of())));
		told.clear();
	}

	/** Кто кого увидел и кто кого потерял из виду. */
	void tick() {
		for (ServerPlayer player : level.players()) {
			if (player.isPassenger() && !player.connection.hasClientLoaded() && Ride.host(player) != null) {
				// игра покажет ему лодку, только когда он пошевелится, а до тех пор он висел бы на палубе без неё
				level.getChunkSource().move(player);
			}
		}
		landed.forEach(this::farewell);
		landed.removeIf(one -> one.left == 0);
		// раньше чанков: как только придёт последний, игрок начнёт считать свет, а в нём и то, где внутри не видно моря
		refit();
		// раньше знакомств: новым зрителям расскажут сразу всё
		news();
		work();
		for (ServerConstruct construct : constructs.all()) {
			construct.watchers.keySet().removeIf(this::gone);
			if (construct.embodied()) {
				Shadow shadow = new Shadow(construct.frame(), construct.box());
				for (ServerPlayer player : level.players()) {
					watch(construct, shadow, player);
				}
				construct.from = 0;
			}
		}
		// после знакомств: если рука перешла на отломившийся кусок, сперва игрок узнаёт о нём, а потом — что целое отпустили
		for (ServerConstruct construct : constructs.all()) {
			if (construct.regripped) {
				construct.regripped = false;
				GripPayload message = Grips.message(construct, false);
				construct.watchers.keySet().forEach(player -> ServerPlayNetworking.send(player, message));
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
		if (!meets(player, shadow, given == null ? 0 : SLACK)) {
			if (given != null) {
				construct.watchers.remove(player);
				forget(construct, player, given);
			}
			return;
		}
		if (given == null) {
			given = greet(construct, player);
		}
		if (given.size() < construct.columns().size()) {
			give(construct, player, given);
		}
	}

	/** Видит ли он её и поймёт ли, что ему о ней скажут. */
	private boolean meets(ServerPlayer player, Shadow shadow, double margin) {
		return sees(player, shadow, margin) && ServerPlayNetworking.canSend(player, AppearPayload.TYPE);
	}

	/** Знакомит игрока с конструкцией. Чанки ей ещё предстоит {@link #give отдать}. */
	private LongOpenHashSet greet(ServerConstruct construct, ServerPlayer player) {
		LongOpenHashSet given = new LongOpenHashSet();
		construct.watchers.put(player, given);
		ServerPlayNetworking.send(player, new AppearPayload(construct.uuid, construct.plot, step, construct.columns().size(), motion(construct), construct.from));
		construct.satchel.all(construct.id).forEach(data -> ServerPlayNetworking.send(player, data));
		if (!construct.works().all().isEmpty()) {
			ServerPlayNetworking.send(player, WorkPayload.of(construct.id, construct.works().all()));
		}
		if (!construct.rooms().cells().isEmpty()) {
			RoomsPayload.of(construct, construct.rooms().cells().keySet(), true).forEach(part -> ServerPlayNetworking.send(player, part));
		}
		if (construct.wave != null && construct.from == 0) {
			// отколовшийся кусок донашивает волну целого, и игрок это знает сам
			ServerPlayNetworking.send(player, message(construct));
		}
		if (construct.grip != null || construct.pinned) {
			ServerPlayNetworking.send(player, Grips.message(construct, false));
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
		return given;
	}

	/**
	 * Блоки мира из этой коробки только что стали конструкцией. Игрок узнаёт о ней сразу: что блоков на прежнем месте больше нет, игра
	 * скажет ему ещё до конца тика, а он к тому времени уже придержит прежнюю картинку.
	 */
	void lift(ServerConstruct construct, Patch box) {
		Shadow shadow = new Shadow(construct.frame(), construct.box());
		for (ServerPlayer player : level.players()) {
			if (meets(player, shadow, 0)) {
				greet(construct, player);
				ServerPlayNetworking.send(player, new LiftPayload(construct.id, box));
			}
		}
	}

	/** По конструкции пошла волна. */
	void wave(ServerConstruct construct) {
		construct.watchers.keySet().forEach(player -> ServerPlayNetworking.send(player, message(construct)));
	}

	private WavePayload message(ServerConstruct construct) {
		return new WavePayload(construct.id, construct.wave, (int) (level.getGameTime() - construct.waved));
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

	private static void forget(ServerConstruct construct, ServerPlayer player, LongOpenHashSet given) {
		drop(player, given);
		ServerPlayNetworking.send(player, new VanishPayload(construct.id));
	}

	/** Мёртвому игра о чанках не говорит: ожив, он получит всё заново. Но чанки двора у него храним мы, и сами они не пропадут. */
	private static void drop(ServerPlayer player, LongOpenHashSet given) {
		withdraw(player, given);
		given.forEach(column -> player.connection.send(new ClientboundForgetLevelChunkPacket(new ChunkPos(column))));
	}

	/** Убирает из очереди чанки, которые к нему ещё не ушли. */
	private static void withdraw(ServerPlayer player, LongOpenHashSet given) {
		given.removeIf(column -> {
			boolean waits = player.connection.chunkSender.isPending(column);
			if (waits) {
				player.connection.chunkSender.dropChunk(player, new ChunkPos(column));
			}
			return waits;
		});
	}

	/** Конструкция стала блоками мира. Прощаться с ней рано: этих блоков у игроков ещё нет. */
	void land(ServerConstruct construct, Placement goal) {
		Landed one = new Landed(new LandPayload(construct.id, goal.turn(), new BlockPos(goal.to())));
		construct.watchers.forEach((player, given) -> {
			// что ещё в очереди, уже пустое
			withdraw(player, given);
			one.watchers.put(player.connection, given);
		});
		landed.add(one);
		construct.watchers.clear();
	}

	/** Свет к концу тика не досчитан — или вот он. Кто конструкцию ещё не видит, тому и держать нечего. */
	void dusk(ServerConstruct construct, boolean on) {
		construct.watchers.keySet().forEach(player -> ServerPlayNetworking.send(player, new DuskPayload(construct.id, on)));
	}

	/** Досчитан свет: досылает его тем, кому чанки ушли раньше. */
	void light(ServerConstruct construct) {
		construct.watchers.forEach((player, given) -> given.forEach(column ->
				player.connection.send(new ClientboundLightUpdatePacket(new ChunkPos(column), level.getLightEngine(), null, null))));
		dusk(construct, false);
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
