package dev.dragonfly.client.mixin;

import com.mojang.blaze3d.shaders.ShaderType;
import dev.dragonfly.client.light.ShipShader;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ShaderManager.class)
abstract class ShaderManagerMixin {
	@Shadow
	public abstract @Nullable String getShader(Identifier id, ShaderType type);

	@Inject(method = "getShader", at = @At("HEAD"), cancellable = true)
	private void dragonfly$source(Identifier id, ShaderType type, CallbackInfoReturnable<String> result) {
		String source = ShipShader.source(id, type, this::getShader);
		if (source != null) {
			result.setReturnValue(source);
		}
	}

	/** Собирает его сразу, вместе с остальными: иначе первая же конструкция остановила бы кадр. */
	@Inject(method = "apply(Lnet/minecraft/client/renderer/ShaderManager$Configs;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At("RETURN"))
	private void dragonfly$compile(CallbackInfo info) {
		ShipShader.works();
	}
}
