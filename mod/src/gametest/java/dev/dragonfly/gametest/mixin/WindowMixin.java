package dev.dragonfly.gametest.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Окно проверки не показывается: оно не забирает мышь и клавиатуру у того, кто сидит за компьютером. */
@Mixin(Window.class)
abstract class WindowMixin {
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J", remap = false))
	private long dragonfly$hidden(int width, int height, CharSequence title, long monitor, long share, Operation<Long> create) {
		if (!Boolean.getBoolean("dragonfly.window")) {
			GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
		}
		return create.call(width, height, title, monitor, share);
	}
}
