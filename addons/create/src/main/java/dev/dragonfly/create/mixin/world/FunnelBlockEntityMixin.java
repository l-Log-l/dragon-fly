package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.logistics.funnel.FunnelBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Воронка ждёт, пока заберут то, что она выложила. */
@Mixin(value = FunnelBlockEntity.class, remap = false)
abstract class FunnelBlockEntityMixin extends SmartBlockEntity {
	private FunnelBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = "activateExtractor")
	private void dragonfly$among(Operation<Void> original) {
		Construct.among(level, new AABB(worldPosition).inflate(1), original::call);
	}
}
