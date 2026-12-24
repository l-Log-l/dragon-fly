package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.Hash;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import org.jspecify.annotations.Nullable;

/**
 * Вещи из разбитых блоков. Пока рушится многое, одинаковые ждут друг друга и выпадают полными стопками: иначе после одного падения их
 * лежали бы тысячи, и игра возилась бы с ними дольше, чем с самим крушением.
 */
final class Spoils {
	/** Сломалось больше стольких блоков за тик — это крушение, и длится оно ещё столько тиков. */
	private static final int RUIN = 16, LASTS = 40;
	/** По скольку вещей в стопке: обычно, как после взрыва, и в крушении. */
	private static final int FEW = 16, MANY = 64;
	/** Вместе лежат вещи с одного квадрата мира со стороной {@code 1 << NEAR} блоков. */
	private static final int NEAR = 5;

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

	/** @param pos где был первый из блоков: сейчас там свободно. Если это двор, вещь выпадет на корабле, где бы он ни был */
	private record Pile(BlockPos pos, ItemStack stack, long since) {
	}

	/** Квадрат, в котором что-то сломалось. */
	private static final class Heap {
		/** Стопки, которым ещё есть куда расти. */
		final Map<ItemStack, Pile> piles = new Object2ObjectOpenCustomHashMap<>(ALIKE);
		/** Сколько блоков сломалось за этот тик и до какого тика здесь идёт крушение. */
		int broken;
		long ruin;
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final Long2ObjectOpenHashMap<Heap> heaps = new Long2ObjectOpenHashMap<>();
	/** Полные: этим ждать нечего. */
	private final List<Pile> full = new ArrayList<>();

	Spoils(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Этот блок сейчас сломается. */
	void take(BlockPos pos, BlockState state) {
		if (!level.getGameRules().get(GameRules.BLOCK_DROPS)) {
			return;
		}
		Heap heap = heaps.computeIfAbsent(ChunkPos.asLong(pos.getX() >> NEAR, pos.getZ() >> NEAR), key -> new Heap());
		if (++heap.broken > RUIN) {
			heap.ruin = level.getGameTime() + LASTS;
		}
		BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
		Block.getDrops(state, level, pos, entity, null, ItemStack.EMPTY).forEach(stack -> put(heap, pos, stack));
	}

	private void put(Heap heap, BlockPos pos, ItemStack stack) {
		int most = Math.min(level.getGameTime() < heap.ruin ? MANY : FEW, stack.getMaxStackSize());
		while (!stack.isEmpty()) {
			Pile pile = heap.piles.get(stack);
			if (pile == null) {
				pile = new Pile(pos.immutable(), stack.split(most), level.getGameTime());
				heap.piles.put(pile.stack, pile);
			} else {
				int more = Math.clamp(most - pile.stack.getCount(), 0, stack.getCount());
				pile.stack.grow(more);
				stack.shrink(more);
			}
			if (pile.stack.getCount() >= most) {
				heap.piles.remove(pile.stack);
				full.add(pile);
			}
		}
	}

	/** Конец поломкам этого тика: выпадает всё, чему больше некого ждать. */
	void settle() {
		drop(false);
	}

	/** Выпадает всё. */
	void spill() {
		drop(true);
	}

	private void drop(boolean all) {
		long now = level.getGameTime();
		heaps.values().removeIf(heap -> {
			heap.broken = 0;
			heap.piles.values().removeIf(pile -> (all || now >= heap.ruin || now - pile.since >= LASTS) && full.add(pile));
			return heap.piles.isEmpty() && now >= heap.ruin;
		});
		full.forEach(pile -> Block.popResource(level, constructs.trail().follow(pile.pos), pile.stack));
		full.clear();
	}
}
