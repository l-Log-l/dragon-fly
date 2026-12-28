package dev.dragonfly.cookbook;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import org.jspecify.annotations.Nullable;

/**
 * Заготовка для машин этой книги: блок, который куда-то смотрит и работает от редстоуна. Dragon Fly здесь ни при чём, это обычный Minecraft: на
 * корабле провода, рычаги и отложенные тики живут так же, как на земле.
 */
abstract class MachineBlock extends Block {
	static final EnumProperty<Direction> FACING = BlockStateProperties.FACING;
	static final BooleanProperty POWERED = BlockStateProperties.POWERED;

	MachineBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(FACING, Direction.UP).setValue(POWERED, false));
	}

	/**
	 * Работает: сменился сигнал, или подошёл срок, который блок назвал сам.
	 *
	 * @param way    куда он смотрит
	 * @param signal сила сигнала, от 0 до 15
	 * @return через сколько тиков позвать снова; 0 — только когда сменится сигнал
	 */
	abstract int work(ServerLevel level, BlockPos pos, Direction way, int signal);

	@Override
	protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		int signal = level.getBestNeighborSignal(pos);
		if (state.getValue(POWERED) != signal > 0) {
			level.setBlock(pos, state.setValue(POWERED, signal > 0), Block.UPDATE_CLIENTS);
		}
		int again = work(level, pos, state.getValue(FACING), signal);
		if (again > 0) {
			level.scheduleTick(pos, this, again);
		}
	}

	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, @Nullable Orientation orientation, boolean movedByPiston) {
		// прямо сейчас меняются соседи, и трогать мир рано
		level.scheduleTick(pos, this, 1);
	}

	@Override
	protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
		level.scheduleTick(pos, this, 1);
	}

	/** Смотрит от того, на что его поставили: на стене — от стены, под потолком — вниз. */
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		return defaultBlockState().setValue(FACING, context.getClickedFace());
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, POWERED);
	}

	@Override
	protected BlockState rotate(BlockState state, Rotation rotation) {
		return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
	}

	@Override
	protected BlockState mirror(BlockState state, Mirror mirror) {
		return state.rotate(mirror.getRotation(state.getValue(FACING)));
	}
}
