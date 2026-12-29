package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.zurrtum.create.content.kinetics.base.GeneratingKineticBlockEntity;
import dev.dragonfly.api.device.Devices;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Собрал лопасти или разобрал — корабль стал другим. */
@Mixin(value = MechanicalBearingBlockEntity.class, remap = false)
abstract class MechanicalBearingBlockEntityMixin extends GeneratingKineticBlockEntity {
	private MechanicalBearingBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@Inject(method = {"assemble", "disassemble", "attach"}, at = @At("TAIL"))
	private void dragonfly$changed(CallbackInfo info) {
		if (level != null) {
			Devices.changed(level, worldPosition);
		}
	}
}
