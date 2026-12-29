package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.logistics.depot.EjectorBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Катапульта бросает того, кто на неё встал. */
@Mixin(value = EjectorBlockEntity.class, remap = false)
abstract class EjectorBlockEntityMixin extends SmartBlockEntity {
	private EjectorBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = {"activateDeferred", "nudgeEntities"})
	private void dragonfly$among(Operation<Void> original) {
		Construct.among(level, new AABB(worldPosition).inflate(0.25), original::call);
	}
}
