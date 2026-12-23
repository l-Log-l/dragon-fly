package dev.dragonfly.construct;

import com.mojang.logging.LogUtils;
import dev.dragonfly.entity.Attached;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickContainerAccess;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.slf4j.Logger;

/**
 * Груз: блоки, снятые со своего места вместе со всем, что в них и на них, — вещами в сундуках, отложенными тиками, рамками, факелами.
 * Их ставят в другое место того же измерения в тот же тик. Внутри груза перемены никто не замечает: ничего не выпадает и не
 * обрывается. Соседи на обоих местах узнают о ней, когда всё уже стоит.
 */
final class Cargo {
	private static final Logger LOG = LogUtils.getLogger();
	private static final int SILENT = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
	private static final Direction[] SIDES = Direction.values();

	private record Content(int cell, CompoundTag tag, DataComponentMap components) {
	}

	private final ServerLevel level;
	/** Откуда сняты, по порядку. */
	private final LongArrayList order = new LongArrayList();
	private final LongOpenHashSet cells = new LongOpenHashSet();
	private final List<BlockState> states = new ArrayList<>();
	private final List<Content> contents = new ArrayList<>();
	private final List<ScheduledTick<Block>> blockTicks = new ArrayList<>();
	private final List<ScheduledTick<Fluid>> fluidTicks = new ArrayList<>();
	private final List<BlockAttachedEntity> attached;
	/** Насколько рамки и картины уже сдвинуты от прежнего места. */
	private Vec3i place = Vec3i.ZERO;

	/** Снимает эти блоки, а с ними и то, что без них не удержится: факелы, кнопки, вывески, траву. */
	Cargo(ServerLevel level, LongSet blocks) {
		this.level = level;
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			blocks.forEach(pos -> take(pos, problems));
			for (int i = 0; i < order.size(); i++) {
				for (Direction side : SIDES) {
					long next = BlockPos.offset(order.getLong(i), side);
					if (!cells.contains(next) && follows(BlockPos.of(next))) {
						take(next, problems);
					}
				}
			}
		}
		ticks(LevelChunk::getBlockTicks, blockTicks);
		ticks(LevelChunk::getFluidTicks, fluidTicks);
		attached = order.isEmpty() ? new ArrayList<>() : Attached.on(level, cells, space());
	}

	private void take(long at, ProblemReporter problems) {
		BlockPos pos = BlockPos.of(at);
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || !cells.add(at)) {
			return;
		}
		BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
		if (entity != null) {
			TagValueOutput tag = TagValueOutput.createWithContext(problems.forChild(entity.problemPath()), level.registryAccess());
			entity.saveCustomOnly(tag);
			contents.add(new Content(order.size(), tag.buildResult(), entity.components()));
		}
		order.add(at);
		states.add(state);
		level.setBlock(pos, Blocks.AIR.defaultBlockState(), SILENT);
	}

	/** Осталось ли это висеть в воздухе. Твёрдое держится само: за что — уже решил движок, а жидкость утечёт сама. */
	private boolean follows(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || state.liquid() || !state.getCollisionShape(level, pos).isEmpty()) {
			return false;
		}
		if (!state.canSurvive(level, pos)) {
			return true;
		}
		// паутине и свету опора не нужна: они остаются у того, кто рядом
		for (Direction side : SIDES) {
			if (!level.getBlockState(pos.relative(side)).isAir()) {
				return false;
			}
		}
		return true;
	}

	private <T> void ticks(Function<LevelChunk, TickContainerAccess<T>> container, List<ScheduledTick<T>> found) {
		LongOpenHashSet chunks = new LongOpenHashSet();
		cells.forEach(pos -> chunks.add(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4)));
		for (long chunk : chunks) {
			if (container.apply(level.getChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk))) instanceof LevelChunkTicks<T> ticks) {
				ticks.getAll().filter(tick -> cells.contains(tick.pos().asLong())).forEach(found::add);
			}
		}
		found.sort(ScheduledTick.DRAIN_ORDER);
	}

	private AABB space() {
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (int i = 0; i < order.size(); i++) {
			long pos = order.getLong(i);
			lowX = Math.min(lowX, BlockPos.getX(pos));
			lowY = Math.min(lowY, BlockPos.getY(pos));
			lowZ = Math.min(lowZ, BlockPos.getZ(pos));
			highX = Math.max(highX, BlockPos.getX(pos));
			highY = Math.max(highY, BlockPos.getY(pos));
			highZ = Math.max(highZ, BlockPos.getZ(pos));
		}
		return new AABB(lowX, lowY, lowZ, highX + 1, highY + 1, highZ + 1);
	}

	boolean isEmpty() {
		return cells.isEmpty();
	}

	/** Чанки двора, которые ему понадобятся, если клетка {@code zero} станет нулём конструкции. Номера — от этого нуля. */
	LongSet columns(Vec3i zero) {
		LongOpenHashSet columns = new LongOpenHashSet();
		cells.forEach(cell -> ServerConstruct.reach(columns, BlockPos.getX(cell) - zero.getX(), BlockPos.getZ(cell) - zero.getZ()));
		return columns;
	}

	/**
	 * Переезжает к новой конструкции. Не вышло — всё возвращается, откуда снято, а от конструкции не остаётся ничего.
	 *
	 * @param zero клетка, которая станет её нулём
	 */
	void settle(ServerConstructs constructs, ServerConstruct construct, Vec3i zero) {
		Vec3i offset = construct.zero.subtract(zero);
		try {
			constructs.load(construct);
			put(offset);
		} catch (Throwable failed) {
			for (int i = 0; i < order.size(); i++) {
				level.setBlock(at(i).offset(offset), Blocks.AIR.defaultBlockState(), SILENT);
			}
			put(Vec3i.ZERO);
			constructs.discard(construct);
			throw failed;
		}
		announce(offset);
	}

	/** Ставит всё туда, где это окажется после сдвига от прежнего места. */
	private void put(Vec3i offset) {
		for (int i = 0; i < order.size(); i++) {
			level.setBlock(at(i).offset(offset), states.get(i), SILENT);
		}
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			for (Content content : contents) {
				BlockEntity entity = level.getBlockEntity(at(content.cell).offset(offset));
				if (entity != null) {
					entity.loadCustomOnly(TagValueInput.create(problems.forChild(entity.problemPath()), level.registryAccess(), content.tag));
					entity.setComponents(content.components);
					entity.setChanged();
				}
			}
		}
		schedule(level.getBlockTicks(), blockTicks, offset);
		schedule(level.getFluidTicks(), fluidTicks, offset);
		Vec3i shift = offset.subtract(place);
		attached.replaceAll(entity -> Attached.move(level, entity, shift));
		place = offset;
	}

	/** Говорит соседям на обоих местах, что блоки ушли отсюда туда. */
	private void announce(Vec3i offset) {
		for (int i = 0; i < order.size(); i++) {
			BlockPos from = at(i);
			if (edge(from)) {
				if (level.getBlockState(from).isAir()) {
					level.updateNeighborsAt(from, states.get(i).getBlock());
					Blocks.AIR.defaultBlockState().updateNeighbourShapes(level, from, Block.UPDATE_ALL);
				}
				BlockPos to = from.offset(offset);
				BlockState now = level.getBlockState(to);
				Block.updateOrDestroy(now, Block.updateFromNeighbourShapes(now, level, to), level, to, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}
	}

	private <T> void schedule(LevelTicks<T> ticks, List<ScheduledTick<T>> moving, Vec3i offset) {
		for (ScheduledTick<T> tick : moving) {
			ticks.schedule(new ScheduledTick<>(tick.type(), tick.pos().offset(offset), tick.triggerTick(), tick.priority(), level.nextSubTickCount()));
		}
	}

	private BlockPos at(int i) {
		return BlockPos.of(order.getLong(i));
	}

	/** Есть ли у клетки сосед, который не едет. */
	private boolean edge(BlockPos pos) {
		long key = pos.asLong();
		for (Direction side : SIDES) {
			if (!cells.contains(BlockPos.offset(key, side))) {
				return true;
			}
		}
		return false;
	}
}
