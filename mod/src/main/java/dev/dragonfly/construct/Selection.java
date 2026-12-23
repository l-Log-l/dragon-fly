package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import dev.dragonfly.block.BlockTraits;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Что поедет, если ударить по этому блоку: всё, что с ним связано гранью или ребром, кроме земли. Растёт понемногу, поэтому у игрока
 * предпросмотр большого корабля не задерживает кадр.
 */
public final class Selection {
	/** Земля, камень, руды: на них постройка стоит, но с собой их не берёт. */
	public static final TagKey<Block> GROUND = TagKey.create(Registries.BLOCK, DragonFly.id("ground"));

	private final BlockGetter level;
	/** Больше не искать. */
	private final int most;
	private final LongOpenHashSet blocks = new LongOpenHashSet();
	private final LongArrayFIFOQueue edge = new LongArrayFIFOQueue();

	public Selection(BlockGetter level, BlockPos start, int most) {
		this.level = level;
		this.most = most;
		take(start.asLong(), new BlockPos.MutableBlockPos());
	}

	/** Есть ли блоку куда ехать: он не воздух, не жидкость и не коренная порода. */
	public static boolean movable(BlockGetter level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return !state.isAir() && !state.liquid() && state.getDestroySpeed(level, pos) >= 0;
	}

	/** Держится ли постройка за этот блок. Факелы и трава сами ничего не держат: их увезёт то, на чём они растут. */
	private static boolean holds(BlockGetter level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || state.is(GROUND) || state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT)) {
			return false;
		}
		BlockTraits traits = BlockTraits.of(Block.getId(state));
		return (traits.binds() || traits.dynamic() || !traits.shape().isEmpty()) && movable(level, pos);
	}

	private void take(long at, BlockPos.MutableBlockPos pos) {
		if (!blocks.contains(at) && holds(level, pos.set(at))) {
			blocks.add(at);
			edge.enqueue(at);
		}
	}

	/** Ищет дальше, пока не посмотрит соседей у стольких блоков. */
	public void grow(int budget) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int i = 0; i < budget && !done(); i++) {
			long at = edge.dequeueLong();
			for (int x = -1; x <= 1; x++) {
				for (int y = -1; y <= 1; y++) {
					for (int z = -1; z <= 1; z++) {
						// через угол не держится ничего
						if (x * y * z == 0) {
							take(BlockPos.offset(at, x, y, z), pos);
						}
					}
				}
			}
		}
	}

	/** Найдено всё — или больше, чем можно. */
	public boolean done() {
		return edge.isEmpty() || tooMany();
	}

	public boolean tooMany() {
		return blocks.size() > most;
	}

	/** Найденное. Набор тот же, что растёт дальше. */
	public LongOpenHashSet blocks() {
		return blocks;
	}
}
