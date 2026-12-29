package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.kinetics.fan.NozzleBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Раструб дует во все стороны. */
@Mixin(value = NozzleBlockEntity.class, remap = false)
abstract class NozzleBlockEntityMixin extends SmartBlockEntity {
	@Shadow
	private float range;

	private NozzleBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = {"tick", "lazyTick"})
	private void dragonfly$among(Operation<Void> original) {
		Construct.among(level, new AABB(worldPosition).inflate(range), original::call);
	}
}
