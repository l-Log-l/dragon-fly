package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.client.sodium.SodiumLight;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ShaderChunkRenderer.class, remap = false)
abstract class ShaderChunkRendererMixin {
	@Shadow
	protected GlProgram<ChunkShaderInterface> activeProgram;
	@Unique
	private final SodiumLight dragonfly$light = new SodiumLight(options -> createShader("blocks/block_layer_opaque", options));

	@Shadow
	private GlProgram<ChunkShaderInterface> createShader(String path, ChunkShaderOptions options) {
		throw new AssertionError();
	}

	@WrapMethod(method = "compileProgram")
	private GlProgram<ChunkShaderInterface> dragonfly$shine(ChunkShaderOptions options, Operation<GlProgram<ChunkShaderInterface>> original) {
		GlProgram<ChunkShaderInterface> ours = dragonfly$light.program(options);
		return ours == null ? original.call(options) : ours;
	}

	@Inject(method = "begin", at = @At("TAIL"))
	private void dragonfly$use(CallbackInfo call) {
		dragonfly$light.use(activeProgram);
	}

	@Inject(method = "delete", at = @At("TAIL"))
	private void dragonfly$close(CallbackInfo call) {
		dragonfly$light.close();
	}
}
