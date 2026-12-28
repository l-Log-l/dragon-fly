package dev.dragonfly.construct;

import dev.dragonfly.Faults;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.construct.Blows.Blow;
import dev.dragonfly.engine.protocol.Cracked;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Smashed;
import dev.dragonfly.engine.protocol.Struck;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Что удары конструкций делают с миром: гремят, ломают блоки, оставляют трещины. Что сломалось, уже решил движок; здесь это случается в игре. */
final class Impacts {
	/** Осколки — не больше чем у стольких блоков за тик: при крушении их ломаются тысячи. И дальше стольких блоков их не видно. */
	private static final int SHOWN = 32, SEEN = 128;
	/** Столько тиков движок помнит трещину, и столько же её показывает игра. */
	private static final int HEAL = 400;
	/** Так движок зовёт границу мира. */
	private static final long EDGE = -1;

	private record Broken(long of, BlockPos block, long by, float speed) {
	}

	private record Damaged(long of, BlockPos block, float part) {
	}

	/** Удар, каким его видят моды. */
	private record Knock(ServerLevel level, List<dev.dragonfly.api.Construct> constructs, List<BlockPos> blocks, Vec3 point, double speed, double energy,
			double impulse) implements ConstructEvents.Hit {
	}

	/** Блок, который сейчас сломается, каким его видят моды. */
	private record Breaking(ServerLevel level, BlockPos pos, BlockState state, @Nullable ServerConstruct construct, @Nullable ServerConstruct by,
			double speed) implements ConstructEvents.Smash {
	}

	private static final class Crack {
		final int id;
		long until;

		Crack(int id) {
			this.id = id;
		}
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final Spoils spoils;
	private final Charges charges;
	private final List<Broken> broken = new ArrayList<>();
	private final List<Damaged> damaged = new ArrayList<>();
	/** Удары этого тика; пусто, если моды о них не спрашивали. */
	private final List<Knock> knocks = new ArrayList<>();
	/** Что за этот тик разлетелось на осколки. */
	private final List<RubblePayload.Piece> rubble = new ArrayList<>();
	private final Blows blows = new Blows();
	private final Long2ObjectOpenHashMap<Crack> cracks = new Long2ObjectOpenHashMap<>();
	/** Номера трещин отрицательные: положительные игра раздаёт тем, кто копает. */
	private int lastCrack = Integer.MIN_VALUE;

	Impacts(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
		spoils = new Spoils(level, constructs);
		charges = new Charges(level);
	}

	// что сказал движок

	void struck(Struck now) {
		blows.struck(now);
		if (ConstructEvents.HIT.invoker() != Faults.HUSH) {
			note(now);
		}
	}

	private void note(Struck now) {
		List<dev.dragonfly.api.Construct> who = new ArrayList<>(2);
		List<BlockPos> blocks = new ArrayList<>(2);
		if (meet(now.a, new BlockPos(now.blockAX, now.blockAY, now.blockAZ), who, blocks) && meet(now.b, new BlockPos(now.blockBX, now.blockBY, now.blockBZ), who, blocks)) {
			Vec3 point = new Vec3(Pose.blocks(now.pointX), Pose.blocks(now.pointY), Pose.blocks(now.pointZ));
			knocks.add(new Knock(level, List.copyOf(who), List.copyOf(blocks), point, now.speed, now.energy, now.impulse));
		}
	}

	/** Записывает одного из тех, кто столкнулся. {@code false} — его уже нет. */
	private boolean meet(long body, BlockPos block, List<dev.dragonfly.api.Construct> who, List<BlockPos> blocks) {
		if (body == EDGE) {
			return true;
		}
		ServerConstruct construct = body == 0 ? null : constructs.get(body);
		if (construct != null) {
			who.add(construct);
		}
		blocks.add(construct == null ? block : construct.zero.offset(block));
		return body == 0 || construct != null;
	}

	void smashed(Smashed now) {
		broken.add(new Broken(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.by, now.speed));
	}

	void cracked(Cracked now) {
		damaged.add(new Damaged(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.part));
	}

	// что случилось в игре

	void act() {
		for (Knock one : knocks) {
			// кого мод убрал после первого же удара, того остальные уже не касаются
			if (one.constructs.stream().allMatch(dev.dragonfly.api.Construct::exists)) {
				ConstructEvents.HIT.invoker().hit(one);
			}
		}
		knocks.clear();
		sound();
		broken.forEach(this::smash);
		broken.clear();
		charges.tick();
		for (Damaged one : damaged) {
			crack(one);
		}
		damaged.clear();
		if (level.getGameTime() % HEAL == 0) {
			cracks.values().removeIf(crack -> crack.until < level.getGameTime());
		}
	}

	/** Всё, что могло сломаться в этом тике, сломалось: пора выпасть вещам и разлететься осколкам. */
	void settle() {
		spoils.settle();
		if (!rubble.isEmpty()) {
			scatter();
			rubble.clear();
		}
	}

	/** Сервер останавливается: вещи, которые ещё ждали других таких же, выпадают сейчас. */
	void spill() {
		spoils.spill();
	}

	/** Где этот блок в игре: у рельефа — в мире, у конструкции — во дворе. {@code null} — его уже негде искать. */
	private @Nullable BlockPos place(long body, BlockPos block) {
		ServerConstruct construct = body == 0 ? null : constructs.get(body);
		BlockPos pos = body == 0 ? block : construct == null ? null : construct.zero.offset(block);
		return pos != null && level.isLoaded(pos) ? pos : null;
	}

	private void smash(Broken one) {
		BlockPos pos = place(one.of, one.block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		if (state == null || state.isAir()) {
			return;
		}
		ServerConstruct of = constructs.get(one.of), by = constructs.get(one.by);
		ConstructEvents.SMASH.invoker().smash(new Breaking(level, pos, state, of, by, one.speed));
		if (level.getBlockState(pos) != state) {
			// мод уже решил, что будет вместо него
			return;
		}
		if (charges.takes(state)) {
			ServerPlayer blamed = by == null ? null : constructs.grips().blamed(by);
			charges.burst(pos, of, blamed != null || of == null ? blamed : constructs.grips().blamed(of));
			return;
		}
		rubble.add(new RubblePayload.Piece(pos, state, (int) one.speed));
		remove(pos, state, true);
	}

	/** Ломает блок так, как это сделал бы взрыв: вещи из него и в нём выпадают. Чужой динамит от удара загорается. */
	private void remove(BlockPos pos, BlockState state, boolean struck) {
		if (level.getBlockEntity(pos) instanceof BeehiveBlockEntity hive) {
			hive.emptyAllLivingFromHive(null, state, BeehiveBlockEntity.BeeReleaseStatus.EMERGENCY);
		}
		if (!struck || !(state.getBlock() instanceof TntBlock) || !TntBlock.prime(level, pos)) {
			spoils.take(pos, state);
			state.spawnAfterBreak(level, pos, ItemStack.EMPTY, false);
		}
		level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
		level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(state));
	}

	/** Обломок мельче, чем стоит считать отдельно: он рассыпается на вещи. */
	void crumble(LongSet cells) {
		cells.forEach(cell -> {
			BlockPos pos = BlockPos.of(cell);
			BlockState state = level.getBlockState(pos);
			if (!state.isAir()) {
				rubble.add(new RubblePayload.Piece(pos, state, 0));
				remove(pos, state, false);
			}
		});
	}

	/** Рассказывает об осколках тем, кому их видно. */
	private void scatter() {
		int each = Mth.positiveCeilDiv(rubble.size(), SHOWN);
		List<RubblePayload.Piece> shown = IntStream.range(0, rubble.size()).filter(i -> i % each == 0).mapToObj(rubble::get).toList();
		List<Vec3> places = shown.stream().map(piece -> Constructs.toWorld(level, Vec3.atCenterOf(piece.pos()))).toList();
		for (ServerPlayer player : level.players()) {
			List<RubblePayload.Piece> near = IntStream.range(0, shown.size()).filter(i -> player.getEyePosition().closerThan(places.get(i), SEEN)).mapToObj(shown::get).toList();
			if (!near.isEmpty() && ServerPlayNetworking.canSend(player, RubblePayload.TYPE)) {
				ServerPlayNetworking.send(player, new RubblePayload(constructs.step(), near, each));
			}
		}
	}

	// трещины

	private void crack(Damaged one) {
		BlockPos pos = place(one.of, one.block);
		if (pos != null && !level.getBlockState(pos).isAir()) {
			Crack crack = cracks.computeIfAbsent(pos.asLong(), key -> new Crack(lastCrack++));
			crack.until = level.getGameTime() + HEAL;
			level.destroyBlockProgress(crack.id, pos, Mth.clamp((int) (one.part * 10), 0, 9));
		}
	}

	/** Блок сменился: трещины были на прежнем. */
	void changed(BlockPos pos) {
		Crack crack = cracks.isEmpty() ? null : cracks.remove(pos.asLong());
		if (crack != null) {
			level.destroyBlockProgress(crack.id, pos, -1);
		}
	}

	// звук

	private void sound() {
		for (Blow blow : blows.loud(level.getGameTime())) {
			quake(blow);
			BlockState a = state(blow.a(), blow.blockA()), loud = a == null ? state(blow.b(), blow.blockB()) : a;
			if (loud != null) {
				level.gameEvent(GameEvent.HIT_GROUND, blow.point(), GameEvent.Context.of(loud));
			}
		}
	}

	/** Рассказывает об ударе всем, кому его слышно. */
	private void quake(Blow told) {
		Blow blow = fallen(told);
		ServerConstruct one = constructs.get(blow.a());
		QuakePayload message = blow.told(constructs.step(), one == null ? null : one.frame(), one == null ? Vec3.ZERO : one.center(), state(blow.b(), blow.blockB()), state(blow.a(), blow.blockA()));
		double reach = new Tremor(blow.energy(), blow.mass()).reach();
		for (ServerPlayer player : level.players()) {
			if (player.getEyePosition().closerThan(blow.point(), reach) && ServerPlayNetworking.canSend(player, QuakePayload.TYPE)) {
				ServerPlayNetworking.send(player, message);
			}
		}
	}

	/** Из двух конструкций падает та, что легче, а порядок у движка свой: без этого ядро, пробившее палубу, пылило бы вниз. */
	private Blow fallen(Blow blow) {
		ServerConstruct a = constructs.get(blow.a()), b = constructs.get(blow.b());
		return a != null && b != null && !b.pinned() && (a.pinned() || b.mass() < a.mass()) ? blow.reversed() : blow;
	}

	private @Nullable BlockState state(long body, BlockPos block) {
		BlockPos pos = place(body, block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		return state == null || state.isAir() ? null : state;
	}
}
