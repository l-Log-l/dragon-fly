package dev.dragonfly.construct;

import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.engine.protocol.Cracked;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Smashed;
import dev.dragonfly.engine.protocol.Struck;
import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Что удары конструкций делают с миром: гремят, ломают блоки, оставляют трещины. Что сломалось, уже решил движок; здесь это случается в игре. */
final class Impacts {
	/** Осколки и звук — не больше чем у стольких блоков за тик: при крушении их ломаются тысячи. */
	private static final int SHOWN = 24;
	/** Если сломано больше, вещи складываются в полные стопки, а не по шестнадцать, как после взрыва. */
	private static final int RUIN = 256;
	/** Столько тиков движок помнит трещину, и столько же её показывает игра. */
	private static final int HEAL = 400;
	/** Слышно не больше стольких ударов за тик, а одну и ту же пару — не чаще раза в столько тиков. */
	private static final int HEARD = 8, PAUSE = 4;
	/** Удар слабее этого не слышен, Дж. Дальше громкость растёт с каждым десятикратным: слух устроен так же. */
	private static final double QUIET = 10;

	private record Broken(long of, BlockPos block, long by, float speed) {
	}

	private record Damaged(long of, BlockPos block, float part) {
	}

	/** Сильнейший удар двух тел за тик. */
	private record Blow(long a, long b, BlockPos blockA, BlockPos blockB, Vec3 point, double energy, double mass) {
	}

	private record Pair(long a, long b) {
	}

	/** Пачка одинаковых вещей и где она выпадет. */
	private record Drop(BlockPos pos, ItemStack stack) {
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
	private final List<Broken> broken = new ArrayList<>();
	private final List<Damaged> damaged = new ArrayList<>();
	private final Map<Pair, Blow> blows = new HashMap<>();
	/** Когда пара тел ударялась в последний раз и с какой силой. */
	private final Map<Pair, Blow> heard = new HashMap<>();
	private long quietUntil;
	private final Long2ObjectOpenHashMap<Crack> cracks = new Long2ObjectOpenHashMap<>();
	/** Номера трещин отрицательные: положительные игра раздаёт тем, кто копает. */
	private int lastCrack = Integer.MIN_VALUE;

	Impacts(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	// что сказал движок

	void struck(Struck now) {
		double energy = now.impulse * now.speed / 2;
		if (energy < QUIET) {
			return;
		}
		Pair pair = new Pair(Math.min(now.a, now.b), Math.max(now.a, now.b));
		Blow known = blows.get(pair);
		if (known == null || known.energy < energy) {
			blows.put(pair, new Blow(now.a, now.b, new BlockPos(now.blockAX, now.blockAY, now.blockAZ), new BlockPos(now.blockBX, now.blockBY, now.blockBZ),
					new Vec3(Pose.blocks(now.pointX), Pose.blocks(now.pointY), Pose.blocks(now.pointZ)), energy, now.impulse / now.speed));
		}
	}

	void smashed(Smashed now) {
		broken.add(new Broken(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.by, now.speed));
	}

	void cracked(Cracked now) {
		damaged.add(new Damaged(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.part));
	}

	// что случилось в игре

	/** @return конструкции, у которых кто-то запретил ломать блоки: что от них отвалилось, движку надо решить заново */
	Set<ServerConstruct> act() {
		if (!blows.isEmpty()) {
			sound();
		}
		Set<ServerConstruct> refused = new HashSet<>();
		if (!broken.isEmpty()) {
			Drops drops = new Drops(broken.size() > RUIN);
			int every = Mth.positiveCeilDiv(broken.size(), SHOWN);
			for (int i = 0; i < broken.size(); i++) {
				smash(broken.get(i), i % every == 0, drops, refused);
			}
			drops.fall();
			broken.clear();
		}
		for (Damaged one : damaged) {
			crack(one);
		}
		damaged.clear();
		if (level.getGameTime() % HEAL == 0) {
			cracks.values().removeIf(crack -> crack.until < level.getGameTime());
		}
		return refused;
	}

	/** Где этот блок в игре: у рельефа — в мире, у конструкции — во дворе. {@code null} — его уже негде искать. */
	private @Nullable BlockPos place(long body, BlockPos block) {
		ServerConstruct construct = body == 0 ? null : constructs.get(body);
		BlockPos pos = body == 0 ? block : construct == null ? null : construct.zero.offset(block);
		return pos != null && level.isLoaded(pos) ? pos : null;
	}

	private void smash(Broken one, boolean shown, Drops drops, Set<ServerConstruct> refused) {
		BlockPos pos = place(one.of, one.block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		if (state == null || state.isAir()) {
			return;
		}
		ServerConstruct of = constructs.get(one.of);
		if (!ConstructEvents.ALLOW_BREAK.invoker().allow(level, pos, state, new ConstructEvents.Hit(of, constructs.get(one.by), one.speed))) {
			constructs.changed(pos);
			if (of != null) {
				refused.add(of);
			}
			return;
		}
		if (shown) {
			level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(state));
		}
		remove(pos, state, drops);
	}

	/** Ломает блок так, как это сделал бы взрыв: вещи из него и в нём выпадают, динамит загорается. */
	private void remove(BlockPos pos, BlockState state, Drops drops) {
		if (!(state.getBlock() instanceof TntBlock) || !TntBlock.prime(level, pos)) {
			drops.of(pos, state);
			state.spawnAfterBreak(level, pos, ItemStack.EMPTY, false);
		}
		level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
		level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(state));
	}

	/** Обломок мельче, чем стоит считать отдельно: он рассыпается на вещи. */
	void crumble(LongSet cells) {
		Drops drops = new Drops(false);
		cells.forEach(cell -> {
			BlockPos pos = BlockPos.of(cell);
			BlockState state = level.getBlockState(pos);
			if (!state.isAir()) {
				level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(state));
				remove(pos, state, drops);
			}
		});
		drops.fall();
	}

	private static final Hash.Strategy<ItemStack> ALIKE = new Hash.Strategy<>() {
		@Override
		public int hashCode(@Nullable ItemStack stack) {
			return ItemStack.hashItemAndComponents(stack);
		}

		@Override
		public boolean equals(@Nullable ItemStack a, @Nullable ItemStack b) {
			return a == b || a != null && b != null && ItemStack.isSameItemSameComponents(a, b);
		}
	};

	/** Вещи из сломанного: одинаковые выпадают пачками. */
	private final class Drops {
		private final Map<ItemStack, Drop> filling = new Object2ObjectOpenCustomHashMap<>(ALIKE);
		private final List<Drop> full = new ArrayList<>();
		private final boolean wanted = level.getGameRules().get(GameRules.BLOCK_DROPS);
		private final int most;

		Drops(boolean ruin) {
			most = ruin ? 64 : 16;
		}

		void of(BlockPos pos, BlockState state) {
			if (wanted) {
				BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
				Block.getDrops(state, level, pos, entity, null, ItemStack.EMPTY).forEach(stack -> add(pos, stack));
			}
		}

		private void add(BlockPos pos, ItemStack stack) {
			while (!stack.isEmpty()) {
				Drop begun = filling.remove(stack);
				ItemStack pile = begun == null ? stack.split(Math.min(most, stack.getMaxStackSize())) : ItemEntity.merge(begun.stack, stack, most);
				Drop now = new Drop(begun == null ? pos : begun.pos, pile);
				if (pile.getCount() >= Math.min(most, pile.getMaxStackSize())) {
					full.add(now);
				} else {
					filling.put(pile, now);
				}
			}
		}

		void fall() {
			full.addAll(filling.values());
			full.forEach(drop -> Block.popResource(level, drop.pos, drop.stack));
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
		long now = level.getGameTime();
		if (now >= quietUntil) {
			heard.clear();
			quietUntil = now + PAUSE;
		}
		List<Blow> loudest = new ArrayList<>(blows.values());
		blows.clear();
		loudest.sort(Comparator.comparingDouble(Blow::energy).reversed());
		int left = HEARD;
		for (Blow blow : loudest) {
			Pair pair = new Pair(Math.min(blow.a, blow.b), Math.max(blow.a, blow.b));
			Blow last = heard.get(pair);
			if (left == 0 || last != null && blow.energy < last.energy * 4) {
				continue;
			}
			left--;
			heard.put(pair, blow);
			BlockState a = state(blow.a, blow.blockA), b = state(blow.b, blow.blockB);
			sound(blow, a);
			if (b != null && (a == null || a.getSoundType() != b.getSoundType())) {
				sound(blow, b);
			}
			BlockState loud = a == null ? b : a;
			if (loud != null) {
				level.gameEvent(GameEvent.HIT_GROUND, blow.point, GameEvent.Context.of(loud));
			}
		}
	}

	private @Nullable BlockState state(long body, BlockPos block) {
		BlockPos pos = place(body, block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		return state == null || state.isAir() ? null : state;
	}

	/** Чем больше энергии, тем громче, а за пределом громкости — тем дальше слышно; чем больше масса, тем ниже. */
	private void sound(Blow blow, @Nullable BlockState state) {
		if (state == null) {
			return;
		}
		double decades = Math.log10(blow.energy / QUIET);
		double volume = decades < 4 ? decades / 4 : Math.min(decades - 3, 4);
		double pitch = Mth.clamp(1 - 0.15 * Math.log10(blow.mass / 1000), 0.5, 1.5) * Mth.nextDouble(level.random, 0.95, 1.05);
		SoundType type = state.getSoundType();
		level.playSound(null, blow.point.x, blow.point.y, blow.point.z, type.getPlaceSound(), SoundSource.BLOCKS, (float) volume * type.getVolume(), (float) pitch * type.getPitch());
	}
}
