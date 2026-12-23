package dev.dragonfly.construct;

import com.mojang.logging.LogUtils;
import dev.dragonfly.entity.Attached;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;

/**
 * Переезд блоков в другое место того же измерения: с содержимым, отложенными тиками и всем, что на них висит. Внутри переезжающего ничего не замечает
 * перемены — ни выпавших предметов, ни оборванных проводов; соседи снаружи узнают о ней, когда всё уже на местах.
 */
final class Relocation {
	private static final Logger LOG = LogUtils.getLogger();
	private static final int SILENT = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

	private record Content(BlockPos to, CompoundTag tag, DataComponentMap components) {
	}

	private Relocation() {
	}

	/**
	 * @param from   какие блоки
	 * @param offset на сколько сдвинуть
	 */
	static void move(ServerLevel level, LongOpenHashSet from, Vec3i offset) {
		LongArrayList cells = new LongArrayList(from);
		BlockState[] states = new BlockState[cells.size()];
		List<Content> contents = new ArrayList<>();
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			for (int i = 0; i < states.length; i++) {
				BlockPos pos = BlockPos.of(cells.getLong(i));
				states[i] = level.getBlockState(pos);
				BlockEntity entity = states[i].hasBlockEntity() ? level.getBlockEntity(pos) : null;
				if (entity != null) {
					TagValueOutput tag = TagValueOutput.createWithContext(problems.forChild(entity.problemPath()), level.registryAccess());
					entity.saveCustomOnly(tag);
					contents.add(new Content(pos.offset(offset), tag.buildResult(), entity.components()));
				}
			}
			BoundingBox box = BoundingBox.encapsulatingPositions(cells.longStream().mapToObj(BlockPos::of).toList()).orElse(null);
			if (box == null) {
				return;
			}
			List<BlockAttachedEntity> attached = Attached.on(level, from, AABB.of(box));
			level.getBlockTicks().copyAreaFrom(level.getBlockTicks(), box, offset);
			level.getFluidTicks().copyAreaFrom(level.getFluidTicks(), box, offset);

			for (int i = 0; i < states.length; i++) {
				level.setBlock(BlockPos.of(cells.getLong(i)), Blocks.AIR.defaultBlockState(), SILENT);
			}
			for (int i = 0; i < states.length; i++) {
				level.setBlock(BlockPos.of(cells.getLong(i)).offset(offset), states[i], SILENT);
			}
			for (Content content : contents) {
				BlockEntity entity = level.getBlockEntity(content.to);
				if (entity != null) {
					entity.loadCustomOnly(TagValueInput.create(problems.forChild(entity.problemPath()), level.registryAccess(), content.tag));
					entity.setComponents(content.components);
					entity.setChanged();
				}
			}
			attached.forEach(entity -> Attached.move(level, entity, offset));
		}
		for (int i = 0; i < states.length; i++) {
			BlockPos pos = BlockPos.of(cells.getLong(i));
			if (edge(from, pos)) {
				level.updateNeighborsAt(pos, states[i].getBlock());
				Blocks.AIR.defaultBlockState().updateNeighbourShapes(level, pos, Block.UPDATE_ALL);
				BlockPos there = pos.offset(offset);
				BlockState now = level.getBlockState(there);
				Block.updateOrDestroy(now, Block.updateFromNeighbourShapes(now, level, there), level, there, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}
	}

	/** Есть ли у клетки сосед, который не переезжает. */
	private static boolean edge(LongOpenHashSet from, BlockPos pos) {
		long key = pos.asLong();
		for (Direction side : Direction.values()) {
			if (!from.contains(BlockPos.offset(key, side))) {
				return true;
			}
		}
		return false;
	}
}
