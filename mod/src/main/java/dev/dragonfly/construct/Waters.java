package dev.dragonfly.construct;

import dev.dragonfly.block.Fluids;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;

/**
 * Вода при спуске и посадке: что из неё корабельное, а что — море. Где внутри корабля сухо, говорит движок: для него это и есть
 * отсеки, на которых корабль плавает.
 */
final class Waters {
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final Direction[] SIDES = Direction.values();

	private Waters() {
	}

	/** Слой моря у борта. */
	private record Layer(int y, Fluid fluid) {
	}

	// спуск

	/**
	 * Блоки корабля уже во дворе. То, что налито в него самим игроком — бассейн, грядка с водой, — едет с ним. А если корпус строили
	 * прямо в воде, она осталась и внутри, на том же уровне; это море, морем оно и остаётся, а внутри сухо. Дыру, которую корабль
	 * оставил в море, вода закрывает сразу: иначе он повис бы над ней.
	 */
	static void launch(ServerConstructs constructs, ServerConstruct construct, Cargo cargo) {
		ServerLevel level = construct.level();
		LongOpenHashSet beside = beside(level, cargo);
		if (beside.isEmpty()) {
			return;
		}
		construct.fit(Rooms.ask(constructs.engine(), construct));
		Placement there = cargo.place(), back = there.back();
		Set<Layer> sea = new HashSet<>();
		beside.forEach(cell -> {
			FluidState fluid = level.getFluidState(BlockPos.of(cell));
			if (fluid.isSource() && !inside(construct, there.of(cell))) {
				sea.add(new Layer(BlockPos.getY(cell), fluid.getType()));
			}
		});
		LongOpenHashSet holes = new LongOpenHashSet(cargo.cells());
		construct.rooms().each((cell, room) -> {
			BlockPos inside = cell.offset(construct.zero), outside = back.of(inside);
			BlockState state = level.getBlockState(outside);
			if (state.liquid() && !sea.contains(layer(outside, state.getFluidState()))) {
				Fluid fluid = state.getFluidState().getType();
				level.setBlock(inside, state, Cargo.SILENT);
				level.setBlock(outside, AIR, Cargo.SILENT);
				level.scheduleTick(inside, fluid, fluid.getTickDelay(level));
			}
			holes.add(outside.asLong());
		});
		leave(level, cargo, sea);
		heal(level, holes);
		constructs.tell(construct);
	}

	/** Лежит ли эта клетка двора в одном из отсеков. */
	private static boolean inside(ServerConstruct construct, long yard) {
		return construct.room(BlockPos.of(yard)) >= 0;
	}

	private static Layer layer(BlockPos pos, FluidState fluid) {
		return new Layer(pos.getY(), Fluids.source(fluid.getType()));
	}

	/** Клетки с жидкостью вплотную к блокам корабля. Пусто — вода ни при чём. */
	private static LongOpenHashSet beside(ServerLevel level, Cargo cargo) {
		LongOpenHashSet found = new LongOpenHashSet();
		LongSet cells = cargo.cells();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		cells.forEach(cell -> {
			for (Direction side : SIDES) {
				long next = BlockPos.offset(cell, side);
				if (!cells.contains(next) && !level.getFluidState(pos.set(next)).isEmpty()) {
					found.add(next);
				}
			}
		});
		return found;
	}

	/** Блоки, в которых стояла морская вода, выходят из неё сухими, а она остаётся. */
	private static void leave(ServerLevel level, Cargo cargo, Set<Layer> sea) {
		cargo.cells().forEach(cell -> {
			BlockPos from = BlockPos.of(cell), there = cargo.place().of(from);
			BlockState state = level.getBlockState(there);
			if (state.hasProperty(BlockStateProperties.WATERLOGGED) && state.getValue(BlockStateProperties.WATERLOGGED) && sea.contains(layer(from, state.getFluidState()))) {
				level.setBlock(there, state.setValue(BlockStateProperties.WATERLOGGED, false), Cargo.SILENT);
				level.setBlock(from, state.getFluidState().createLegacyBlock(), Cargo.SILENT);
			}
		});
	}

	/** Вода закрывает пустоты по правилу самой игры: клетка между двумя источниками становится источником. Слой за слоем, со дна. */
	private static void heal(ServerLevel level, LongSet holes) {
		Int2ObjectRBTreeMap<LongOpenHashSet> layers = new Int2ObjectRBTreeMap<>();
		holes.forEach(cell -> layers.computeIfAbsent(BlockPos.getY(cell), y -> new LongOpenHashSet()).add(cell));
		LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
		for (LongOpenHashSet layer : layers.values()) {
			layer.forEach(queue::enqueue);
			while (!queue.isEmpty()) {
				BlockPos pos = BlockPos.of(queue.dequeueLong());
				if (!level.getBlockState(pos).isAir() || !fill(level, pos)) {
					continue;
				}
				for (Direction side : Direction.Plane.HORIZONTAL) {
					long next = BlockPos.offset(pos.asLong(), side);
					if (layer.contains(next)) {
						queue.enqueue(next);
					}
				}
			}
		}
	}

	private static boolean fill(ServerLevel level, BlockPos pos) {
		for (Direction side : Direction.Plane.HORIZONTAL) {
			FluidState beside = level.getFluidState(pos.relative(side));
			if (beside.isSource() && beside.getType() instanceof FlowingFluid fluid) {
				FluidState now = fluid.getNewLiquid(level, pos, AIR);
				if (now.isSource()) {
					level.setBlock(pos, now.createLegacyBlock(), Cargo.SILENT);
					return true;
				}
			}
		}
		return false;
	}

	// посадка

	/** Текущая вода остаётся во дворе и там пропадает: в мире источник пустит новую. */
	static void still(ServerConstruct construct) {
		dry(construct, Integer.MAX_VALUE);
	}

	/**
	 * Обрывает всё, что течёт ниже киля. Само туда не натечёт, но водопад, который лился с острова на землю, при спуске уезжает вместе с ним, а днище
	 * могут и сломать: столбы жидкости волочились бы за кораблём по небу.
	 */
	static void drain(ServerConstruct construct) {
		if (construct.box().minY < construct.solid().minY) {
			dry(construct, construct.zero.getY() + (int) construct.solid().minY);
		}
	}

	private static void dry(ServerConstruct construct, int below) {
		ServerLevel level = construct.level();
		for (long key : construct.occupied()) {
			SectionPos at = SectionPos.of(key);
			LevelChunk chunk = construct.chunk(at.x(), at.z());
			LevelChunkSection section = chunk == null ? null : chunk.getSection(level.getSectionIndexFromSectionY(at.y()));
			for (int i = 0; section != null && i < 4096 && section.maybeHas(Construct::runs); i++) {
				if (at.minBlockY() + (i >> 8) < below && Construct.runs(section.getBlockState(i & 15, i >> 8, i >> 4 & 15))) {
					level.setBlock(new BlockPos(at.minBlockX() + (i & 15), at.minBlockY() + (i >> 8), at.minBlockZ() + (i >> 4 & 15)), AIR, Cargo.SILENT);
				}
			}
		}
	}

	/** Расчищает место: что не помешало встать, но стоит на нём, — трава, цветы, провод — рассыпается, а вода расступается. */
	static void clear(ServerConstruct construct, Cargo cargo, Placement goal) {
		ServerLevel level = construct.level();
		cargo.cells().forEach(cell -> {
			BlockPos pos = goal.of(BlockPos.of(cell));
			BlockState state = level.getBlockState(pos);
			FluidState fluid = state.getFluidState();
			if (fluid.isSource() && fluid.is(FluidTags.WATER) && !inside(construct, cell)) {
				cargo.soak(pos.asLong());
			}
			if (!state.isAir() && !state.liquid()) {
				Block.dropResources(state, level, pos, state.hasBlockEntity() ? level.getBlockEntity(pos) : null);
			}
		});
	}

	/** Корабль стоит в мире. Там, где в нём было сухо, сухо и останется, а натёкшее в трюм становится блоками воды, со дна. */
	static void land(ServerConstruct construct, Cargo cargo) {
		ServerLevel level = construct.level();
		Rooms rooms = construct.rooms();
		Placement goal = cargo.place();
		LongSet blocks = cargo.cells();
		LongArrayList[] within = new LongArrayList[rooms.count()];
		rooms.each((cell, room) -> {
			BlockPos yard = cell.offset(construct.zero), pos = goal.of(yard);
			if (!blocks.contains(yard.asLong())) {
				dry(level, pos);
			}
			if (rooms.fill(room) != null) {
				if (within[room] == null) {
					within[room] = new LongArrayList();
				}
				within[room].add(pos.asLong());
			}
		});
		for (int i = 0; i < within.length; i++) {
			if (within[i] != null) {
				pour(level, within[i], rooms.fill(i).fluid(), Math.round(rooms.fill(i).water()));
			}
		}
	}

	/** Осушает клетку мира, которая теперь внутри корабля. Водоросли без воды не живут. */
	private static void dry(ServerLevel level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.getFluidState().isEmpty()) {
			return;
		}
		if (state.hasProperty(BlockStateProperties.WATERLOGGED)) {
			level.setBlock(pos, state.setValue(BlockStateProperties.WATERLOGGED, false), Cargo.SILENT);
			return;
		}
		if (!state.liquid()) {
			Block.dropResources(state, level, pos);
		}
		level.setBlock(pos, AIR, Cargo.SILENT);
	}

	private static void pour(ServerLevel level, LongArrayList cells, Fluid fluid, int blocks) {
		BlockState liquid = fluid.defaultFluidState().createLegacyBlock();
		cells.sort((a, b) -> Integer.compare(BlockPos.getY(a), BlockPos.getY(b)));
		for (int i = 0; i < cells.size() && blocks > 0; i++) {
			BlockPos pos = BlockPos.of(cells.getLong(i));
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) {
				level.setBlock(pos, liquid, Cargo.SILENT);
				level.scheduleTick(pos, fluid, fluid.getTickDelay(level));
				blocks--;
			} else if (fluid.is(FluidTags.WATER) && state.hasProperty(BlockStateProperties.WATERLOGGED) && !state.getValue(BlockStateProperties.WATERLOGGED)) {
				level.setBlock(pos, state.setValue(BlockStateProperties.WATERLOGGED, true), Cargo.SILENT);
				blocks--;
			}
		}
	}
}
