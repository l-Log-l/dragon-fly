package dev.dragonfly.construct;

import dev.dragonfly.block.Fluids;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.RoomView;
import it.unimi.dsi.fastutil.ints.Int2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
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

	/**
	 * Отсеки конструкции.
	 *
	 * @param views что в каждом
	 * @param cells клетка двора → номер отсека
	 */
	record Rooms(RoomView[] views, Long2IntOpenHashMap cells) {
		static Rooms of(ServerConstructs constructs, ServerConstruct construct) {
			EngineWorld engine = constructs.engine();
			engine.questions().rooms(construct.id, true);
			ByteBuffer answer = engine.ask();
			RoomView[] views = new RoomView[answer.getInt()];
			for (int i = 0; i < views.length; i++) {
				views[i] = new RoomView();
				views[i].read(answer);
			}
			Long2IntOpenHashMap cells = new Long2IntOpenHashMap();
			cells.defaultReturnValue(-1);
			for (int sections = answer.getInt(); sections > 0; sections--) {
				BlockPos corner = construct.zero.offset(answer.getInt() << 4, answer.getInt() << 4, answer.getInt() << 4);
				for (int rows = answer.getInt(); rows > 0; rows--) {
					int row = answer.get() & 255, bits = answer.getShort() & 0xffff, room = answer.getInt();
					for (; bits != 0; bits &= bits - 1) {
						cells.put(BlockPos.asLong(corner.getX() + Integer.numberOfTrailingZeros(bits), corner.getY() + (row >> 4), corner.getZ() + (row & 15)), room);
					}
				}
			}
			return new Rooms(views, cells);
		}

		boolean contains(long cell) {
			return cells.containsKey(cell);
		}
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
		Rooms rooms = Rooms.of(constructs, construct);
		Placement there = cargo.place(), back = there.back();
		Set<Layer> sea = new HashSet<>();
		beside.forEach(cell -> {
			FluidState fluid = level.getFluidState(BlockPos.of(cell));
			if (fluid.isSource() && !rooms.contains(there.of(cell))) {
				sea.add(new Layer(BlockPos.getY(cell), fluid.getType()));
			}
		});
		LongOpenHashSet holes = new LongOpenHashSet(cargo.cells());
		for (Long2IntMap.Entry entry : rooms.cells.long2IntEntrySet()) {
			BlockPos inside = BlockPos.of(entry.getLongKey()), outside = back.of(inside);
			BlockState state = level.getBlockState(outside);
			if (state.liquid() && !sea.contains(layer(outside, state.getFluidState()))) {
				Fluid fluid = state.getFluidState().getType();
				level.setBlock(inside, state, Cargo.SILENT);
				level.setBlock(outside, AIR, Cargo.SILENT);
				level.scheduleTick(inside, fluid, fluid.getTickDelay(level));
			}
			holes.add(outside.asLong());
		}
		leave(level, cargo, sea);
		heal(level, holes);
		constructs.tell(construct);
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

	/** Расчищает место: что не помешало встать, но стоит на нём, — трава, цветы, провод — рассыпается, а вода расступается. */
	static void clear(ServerLevel level, Cargo cargo, Placement goal, Rooms rooms) {
		cargo.cells().forEach(cell -> {
			BlockPos pos = goal.of(BlockPos.of(cell));
			BlockState state = level.getBlockState(pos);
			FluidState fluid = state.getFluidState();
			if (fluid.isSource() && fluid.is(FluidTags.WATER) && !rooms.contains(cell)) {
				cargo.soak(pos.asLong());
			}
			if (!state.isAir() && !state.liquid()) {
				Block.dropResources(state, level, pos, state.hasBlockEntity() ? level.getBlockEntity(pos) : null);
			}
		});
	}

	/** Корабль стоит в мире. Там, где в нём было сухо, сухо и останется, а натёкшее в трюм становится блоками воды, со дна. */
	static void land(ServerLevel level, Cargo cargo, Rooms rooms) {
		Placement goal = cargo.place();
		LongSet blocks = cargo.cells();
		LongArrayList[] within = new LongArrayList[rooms.views.length];
		for (Long2IntMap.Entry entry : rooms.cells.long2IntEntrySet()) {
			long cell = entry.getLongKey();
			int room = entry.getIntValue();
			BlockPos pos = goal.of(BlockPos.of(cell));
			if (!blocks.contains(cell)) {
				dry(level, pos);
			}
			if (rooms.views[room].water > 0) {
				if (within[room] == null) {
					within[room] = new LongArrayList();
				}
				within[room].add(pos.asLong());
			}
		}
		for (int i = 0; i < within.length; i++) {
			if (within[i] != null) {
				pour(level, within[i], Fluids.of(rooms.views[i].kind), Math.round(rooms.views[i].water));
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
