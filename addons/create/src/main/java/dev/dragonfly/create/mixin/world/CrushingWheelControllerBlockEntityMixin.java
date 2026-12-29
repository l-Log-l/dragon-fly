package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Дробилка затягивает того, кто на неё встал. */
@Mixin(value = CrushingWheelControllerBlockEntity.class, remap = false)
abstract class CrushingWheelControllerBlockEntityMixin extends SmartBlockEntity {
	private CrushingWheelControllerBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = "tick")
	private void dragonfly$among(Operation<Void> original) {
		Construct.among(level, new AABB(worldPosition).inflate(0.5), original::call);
	}
}
