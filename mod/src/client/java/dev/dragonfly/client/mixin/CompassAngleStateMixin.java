package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CompassAngleState.class)
abstract class CompassAngleStateMixin {
	/** Магнетит на корабле ведёт к кораблю. Пока корабля не видно, где он — неизвестно, и стрелка крутится. */
	@ModifyExpressionValue(method = "calculate", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/item/properties/numeric/CompassAngleState$CompassTarget;get(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/ItemOwner;)Lnet/minecraft/core/GlobalPos;"))
	private @Nullable GlobalPos dragonfly$ship(@Nullable GlobalPos target, @Local(argsOnly = true) ClientLevel level) {
		if (target == null || !Yard.contains(target.pos())) {
			return target;
		}
		Construct construct = target.dimension() == level.dimension() ? Constructs.at(level, target.pos()) : null;
		return construct == null ? null : GlobalPos.of(target.dimension(), BlockPos.containing(construct.toWorld(Vec3.atCenterOf(target.pos()))));
	}
}
