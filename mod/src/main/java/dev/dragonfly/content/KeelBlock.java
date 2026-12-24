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
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Киль — сердце судна: спускает всё, что с ним связано. */
public final class KeelBlock extends LaunchBlock {
	public static final MapCodec<KeelBlock> CODEC = simpleCodec(KeelBlock::new);

	public KeelBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected MapCodec<KeelBlock> codec() {
		return CODEC;
	}

	@Override
	public BlockState placed(BlockState state, boolean aboard) {
		return state.setValue(AFLOAT, aboard);
	}

	@Override
	protected boolean turn(BlockState state, ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException {
		ServerConstruct construct = ServerConstructs.at(level, pos);
		if (construct == null) {
			Shipyards.launch(level, pos, who);
			return true;
		}
		Shipyards.land(construct, pos, false, who);
		return false;
	}

	@Override
	protected void sound(ServerLevel level, BlockPos pos, boolean launched) {
		level.playSound(null, pos, launched ? SoundEvents.COPPER_BULB_TURN_ON : SoundEvents.COPPER_BULB_TURN_OFF, SoundSource.BLOCKS);
	}
}
