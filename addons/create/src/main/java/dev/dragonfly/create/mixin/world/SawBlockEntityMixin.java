package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.content.kinetics.base.BlockBreakingKineticBlockEntity;
import com.zurrtum.create.content.kinetics.saw.SawBlock;
import com.zurrtum.create.content.kinetics.saw.SawBlockEntity;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Дерево падает от пилы, а где пила, меряется по кораблю. */
@Mixin(value = SawBlockEntity.class, remap = false)
abstract class SawBlockEntityMixin extends BlockBreakingKineticBlockEntity {
	private SawBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapOperation(method = "dropItemFromCutTree", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;atLowerCornerOf(Lnet/minecraft/core/Vec3i;)Lnet/minecraft/world/phys/Vec3;", remap = true))
	private Vec3 dragonfly$away(Vec3i way, Operation<Vec3> original) {
		Vec3 facing = getBlockState().getValue(SawBlock.FACING).getUnitVec3();
		Vec3 turned = Overboard.way(level, facing, worldPosition, breakingPos);
		return turned == facing ? original.call(way) : turned;
	}
}
