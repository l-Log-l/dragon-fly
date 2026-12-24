package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin {
	@Shadow
	private static @Nullable Container getBlockContainer(Level level, BlockPos pos, BlockState state) {
		throw new AssertionError();
	}

	/** Погрузка у причала: воронка, выбрасыватель и сборщик достают до сундука соседа — корабля или берега, — если он стоит в их клетке. */
	@ModifyReturnValue(
		method = "getContainerAt(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;DDD)Lnet/minecraft/world/Container;",
		at = @At("RETURN")
	)
	private static @Nullable Container dragonfly$alongside(@Nullable Container own, Level level, BlockPos pos, BlockState state, double x, double y, double z) {
		if (own != null || Constructs.of(level).isEmpty()) {
			return own;
		}
		Container[] found = {null};
		Constructs.everywhere(level, new Vec3(x, y, z), 0, at -> {
			BlockPos cell = BlockPos.containing(at);
			if (found[0] == null && !cell.equals(pos)) {
				found[0] = getBlockContainer(level, cell, level.getBlockState(cell));
			}
		});
		return found[0];
	}
}
