package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Constructs;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Книга на корабле поворачивается к тому, кто подошёл: он в мире, а стол во дворе. */
@Mixin(EnchantingTableBlockEntity.class)
abstract class EnchantingTableBlockEntityMixin {
	@WrapOperation(method = "bookAnimationTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getX()D"))
	private static double dragonfly$x(Player player, Operation<Double> original, Level level, BlockPos table) {
		return dragonfly$beside(level, player, table).x;
	}

	@WrapOperation(method = "bookAnimationTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getZ()D"))
	private static double dragonfly$z(Player player, Operation<Double> original, Level level, BlockPos table) {
		return dragonfly$beside(level, player, table).z;
	}

	@Unique
	private static Vec3 dragonfly$beside(Level level, Player player, BlockPos table) {
		return Constructs.beside(level, player.position(), Vec3.atCenterOf(table));
	}
}
