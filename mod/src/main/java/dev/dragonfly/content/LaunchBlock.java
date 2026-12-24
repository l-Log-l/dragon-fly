package dev.dragonfly.content;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ShipPart;
import dev.dragonfly.construct.ServerConstructs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

/** Блок, который по щелчку или новому сигналу редстоуна спускает постройку, а на ходу — сажает. Компаратор видит, спущена ли она. */
public abstract class LaunchBlock extends Block implements ShipPart {
	/** Спущена ли постройка. */
	public static final BooleanProperty AFLOAT = BooleanProperty.create("afloat");
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

	protected LaunchBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(AFLOAT, false).setValue(POWERED, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(AFLOAT, POWERED);
	}

	/**
	 * Спускает или сажает.
	 *
	 * @param who кто щёлкнул; {@code null} — редстоун
	 * @return спустил ли
	 */
	protected abstract boolean turn(BlockState state, ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException;

	/** Чем это слышно. */
	protected abstract void sound(ServerLevel level, BlockPos pos, boolean launched);

	/** Поставленный у включённого провода не срабатывает: нужен новый сигнал. */
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		return placed(defaultBlockState(), ServerConstructs.aboard(context.getClickedPos())).setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (level instanceof ServerLevel server && player instanceof ServerPlayer asking) {
			press(state, server, pos, asking);
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, @Nullable Orientation orientation, boolean movedByPiston) {
		boolean powered = level.hasNeighborSignal(pos);
		if (powered != state.getValue(POWERED)) {
			level.setBlock(pos, state.setValue(POWERED, powered), Block.UPDATE_CLIENTS);
			if (powered) {
				// сейчас меняются соседи, а спуск сменил бы их всех разом
				level.scheduleTick(pos, this, 1);
			}
		}
	}

	@Override
	protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		press(state, level, pos, null);
	}

	private void press(BlockState state, ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) {
		try {
			sound(level, pos, turn(state, level, pos, who));
		} catch (AssemblyException refused) {
			Shipyards.say(who, refused.reason());
			level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
		}
	}

	@Override
	protected boolean hasAnalogOutputSignal(BlockState state) {
		return true;
	}

	@Override
	protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction side) {
		return state.getValue(AFLOAT) ? 15 : 0;
	}
}
