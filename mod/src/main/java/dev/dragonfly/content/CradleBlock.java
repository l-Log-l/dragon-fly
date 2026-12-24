package dev.dragonfly.content;

import com.mojang.serialization.MapCodec;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Сборочный стапель: собирает ровно то, что склеено с ним {@link GlueItem клеем}, и сам едет вместе со всеми.
 *
 * <p>На корабле, который он собрал, он светится и по щелчку сажает его. А приехавший чужим грузом остаётся стапелем: склеенную с ним
 * шлюпку отделит от корабля.
 */
public final class CradleBlock extends LaunchBlock {
	public static final MapCodec<CradleBlock> CODEC = simpleCodec(CradleBlock::new);

	public CradleBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected MapCodec<CradleBlock> codec() {
		return CODEC;
	}

	/** Собрал ли он этот корабль сам, решает не переезд, а {@link #turn}. */
	@Override
	public BlockState placed(BlockState state, boolean aboard) {
		return aboard ? state : state.setValue(AFLOAT, false);
	}

	@Override
	protected boolean turn(BlockState state, ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException {
		ServerConstruct ship = ServerConstructs.at(level, pos);
		if (ship != null && (state.getValue(AFLOAT) || !Shipyards.holdsPart(ship, pos))) {
			Shipyards.land(ship, pos, true, who);
			return false;
		}
		BlockPos now = Shipyards.glued(level, pos, who);
		level.setBlock(now, level.getBlockState(now).setValue(AFLOAT, true), Block.UPDATE_ALL);
		return true;
	}

	@Override
	protected void sound(ServerLevel level, BlockPos pos, boolean launched) {
		level.playSound(null, pos, SoundEvents.CRAFTER_CRAFT, SoundSource.BLOCKS, 1, launched ? 0.8f : 0.6f);
		level.playSound(null, pos, launched ? SoundEvents.HONEY_BLOCK_PLACE : SoundEvents.HONEY_BLOCK_SLIDE, SoundSource.BLOCKS, 1, 0.8f);
	}
}
