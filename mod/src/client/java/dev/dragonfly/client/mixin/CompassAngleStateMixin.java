package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CompassAngleState.class)
abstract class CompassAngleStateMixin {
	/** Магнетит на корабле ведёт к кораблю, а компас возвращения — на палубу, где погиб игрок. Пока неизвестно, где корабль, стрелка крутится. */
	@ModifyExpressionValue(method = "calculate", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/item/properties/numeric/CompassAngleState$CompassTarget;get(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/ItemOwner;)Lnet/minecraft/core/GlobalPos;"))
	private @Nullable GlobalPos dragonfly$ship(@Nullable GlobalPos target, @Local(argsOnly = true) ClientLevel level) {
		if (target == null || !Yard.contains(target.pos())) {
			return target;
		}
		BlockPos at = target.dimension() == level.dimension() ? ClientConstructs.of(level).where(target.pos()) : null;
		return at == null ? null : GlobalPos.of(target.dimension(), at);
	}
}
