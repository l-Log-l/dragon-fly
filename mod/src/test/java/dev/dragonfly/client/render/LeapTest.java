package dev.dragonfly.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Кто за кем прыгает, когда по кораблю идёт волна. */
class LeapTest implements BlockGetter {
	private static final int UP = Direction.UP.ordinal();
	private final Map<BlockPos, BlockState> blocks = new HashMap<>();

	@BeforeAll
	static void start() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public int getHeight() {
		return 384;
	}

	@Override
	public int getMinY() {
		return -64;
	}

	private void put(int x, int y, int z, BlockState state) {
		blocks.put(new BlockPos(x, y, z), state);
	}

	private void fill(int x1, int y1, int z1, int x2, int y2, int z2) {
		BlockPos.betweenClosed(x1, y1, z1, x2, y2, z2).forEach(pos -> blocks.put(pos.immutable(), Blocks.OAK_PLANKS.defaultBlockState()));
	}

	private void check(int fromX, int fromY, int fromZ, int way, int x, int y, int z) {
		assertEquals(new Leap(new BlockPos(fromX, fromY, fromZ), way), Leap.of(this, new BlockPos(x, y, z), new AABB(0, 0, 0, 7, 5, 9)));
	}

	/** Открытый сверху блок прыгает вверх, накрытый — наружу, зажатый со всех сторон стоит. */
	@Test
	void a_full_block_leaps_where_it_is_open() {
		fill(0, 0, 0, 6, 4, 8);
		check(3, 4, 4, UP, 3, 4, 4);
		check(0, 2, 4, Direction.WEST.ordinal(), 0, 2, 4);
		check(6, 2, 4, Direction.EAST.ordinal(), 6, 2, 4);
		check(3, 2, 0, Direction.NORTH.ordinal(), 3, 2, 0);
		check(3, 0, 4, Direction.DOWN.ordinal(), 3, 0, 4);
		check(3, 2, 4, Leap.NOWHERE, 3, 2, 4);
	}

	/** Стена вокруг пустого трюма прыгает наружу, а не внутрь. */
	@Test
	void a_hull_leaps_outwards() {
		fill(0, 0, 0, 6, 4, 8);
		BlockPos.betweenClosed(1, 1, 1, 5, 3, 7).forEach(pos -> blocks.remove(pos.immutable()));
		check(0, 2, 4, Direction.WEST.ordinal(), 0, 2, 4);
		check(6, 2, 4, Direction.EAST.ordinal(), 6, 2, 4);
		check(3, 2, 8, Direction.SOUTH.ordinal(), 3, 2, 8);
	}

	/** Ковёр прыгает со своей палубой, обе половины двери и снег на ней — тоже. */
	@Test
	void what_stands_on_a_block_leaps_with_it() {
		fill(0, 0, 0, 6, 0, 8);
		put(2, 1, 2, Blocks.RED_CARPET.defaultBlockState());
		check(2, 0, 2, UP, 2, 1, 2);
		BlockState door = Blocks.OAK_DOOR.defaultBlockState();
		put(4, 1, 4, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER));
		put(4, 2, 4, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
		put(4, 3, 4, Blocks.SNOW.defaultBlockState());
		check(4, 0, 4, UP, 4, 1, 4);
		check(4, 0, 4, UP, 4, 2, 4);
		check(4, 0, 4, UP, 4, 3, 4);
	}

	/** Факел на борту едет с тем блоком борта, на котором висит, а фонарь под балкой — с балкой. */
	@Test
	void what_hangs_on_a_block_leaps_with_it() {
		fill(0, 0, 0, 0, 4, 8);
		put(-1, 2, 4, Blocks.WALL_TORCH.defaultBlockState().setValue(WallTorchBlock.FACING, Direction.WEST));
		check(0, 2, 4, Direction.WEST.ordinal(), -1, 2, 4);
		fill(3, 4, 0, 6, 4, 0);
		put(5, 3, 0, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		check(5, 4, 0, UP, 5, 3, 0);
	}

	/** Вода с места не сходит, а одинокая плита прыгает сама. */
	@Test
	void water_stays_and_a_lone_block_leaps_by_itself() {
		put(3, 2, 3, Blocks.WATER.defaultBlockState());
		put(5, 2, 5, Blocks.OAK_SLAB.defaultBlockState());
		check(3, 2, 3, Leap.NOWHERE, 3, 2, 3);
		check(5, 2, 5, UP, 5, 2, 5);
	}
}
