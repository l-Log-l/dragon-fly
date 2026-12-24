package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.client.GunView;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Пока грави-пушка что-то держит, колесо двигает ношу, а мышь с клавишей поворота её крутит. */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
	@WrapOperation(method = "onScroll", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/ScrollWheelHandler;getNextScrollWheelSelection(DII)I"))
	private int dragonfly$reach(double wheel, int slot, int slots, Operation<Integer> original) {
		return GunView.get().wheel(wheel) ? slot : original.call(wheel, slot, slots);
	}

	@WrapWithCondition(method = "turnPlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
	private boolean dragonfly$spin(LocalPlayer player, double x, double y) {
		return !GunView.get().spin(player, x, y);
	}
}
