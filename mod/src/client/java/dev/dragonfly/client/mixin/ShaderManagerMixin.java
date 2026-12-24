package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.shaders.ShaderType;
import dev.dragonfly.client.light.ShipShader;
import dev.dragonfly.client.render.Beam;
import dev.dragonfly.client.render.GlueFilm;
import dev.dragonfly.client.rubble.RubbleView;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderManager.class)
abstract class ShaderManagerMixin {
	@Shadow
	public abstract @Nullable String getShader(Identifier id, ShaderType type);

	@ModifyReturnValue(method = "getShader", at = @At("RETURN"))
	private @Nullable String dragonfly$source(@Nullable String source, Identifier id, ShaderType type) {
		return ShipShader.source(id, type, source, this::getShader);
	}

	/** Собирает его сразу, вместе с остальными: иначе первая же конструкция остановила бы кадр. */
	@Inject(method = "apply(Lnet/minecraft/client/renderer/ShaderManager$Configs;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At("RETURN"))
	private void dragonfly$compile(CallbackInfo info) {
		ShipShader.works();
		ShipShader.waves();
		GlueFilm.prepare();
		Beam.prepare();
		RubbleView.prepare();
	}
}
