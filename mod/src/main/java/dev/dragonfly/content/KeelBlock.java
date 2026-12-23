package dev.dragonfly.content;

import com.mojang.serialization.MapCodec;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ShipPart;
import dev.dragonfly.construct.ServerConstruct;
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

/** Киль — сердце судна: по щелчку или сигналу редстоуна спускает всё, что с ним связано, а на ходу — сажает. */
public final class KeelBlock extends Block implements ShipPart {
	public static final MapCodec<KeelBlock> CODEC = simpleCodec(KeelBlock::new);
	/** На конструкции ли он сейчас. */
	public static final BooleanProperty AFLOAT = BooleanProperty.create("afloat");
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

	public KeelBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(AFLOAT, false).setValue(POWERED, false));
	}

	@Override
	protected MapCodec<KeelBlock> codec() {
		return CODEC;
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(AFLOAT, POWERED);
	}

	/** Поставленный у включённого провода не срабатывает: нужен новый сигнал. */
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		return placed(defaultBlockState(), ServerConstructs.aboard(context.getClickedPos())).setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
	}

	@Override
	public BlockState placed(BlockState state, boolean aboard) {
		return state.setValue(AFLOAT, aboard);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (level instanceof ServerLevel server && player instanceof ServerPlayer asking) {
			turn(server, pos, asking);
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
		turn(level, pos, null);
	}

	private static void turn(ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) {
		ServerConstruct construct = ServerConstructs.at(level, pos);
		try {
			if (construct == null) {
				Shipyards.launch(level, pos, who);
			} else {
				Shipyards.land(construct, who);
			}
			level.playSound(null, pos, construct == null ? SoundEvents.COPPER_BULB_TURN_ON : SoundEvents.COPPER_BULB_TURN_OFF, SoundSource.BLOCKS);
		} catch (AssemblyException refused) {
			Shipyards.say(who, refused.reason());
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
