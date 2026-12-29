package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.logistics.chute.ChuteBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Жёлоб тянет вещи снизу. */
@Mixin(value = ChuteBlockEntity.class, remap = false)
abstract class ChuteBlockEntityMixin extends SmartBlockEntity {
	@Shadow
	public float bottomPullDistance;

	private ChuteBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = "findEntities")
	private void dragonfly$among(float speed, Operation<Void> original) {
		Construct.among(level, new AABB(worldPosition).expandTowards(0, -bottomPullDistance - 1, 0), () -> original.call(speed));
	}
}
