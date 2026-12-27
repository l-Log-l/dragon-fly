package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.sodium.SodiumLight;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderLoader;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderParser;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ShaderLoader.class, remap = false)
abstract class ShaderLoaderMixin {
	@ModifyExpressionValue(method = "loadShader", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/gl/shader/ShaderParser;parseShader(Ljava/lang/String;Lnet/caffeinemc/mods/sodium/client/gl/shader/ShaderConstants;)Lnet/caffeinemc/mods/sodium/client/gl/shader/ShaderParser$ParsedShader;"))
	private static ShaderParser.ParsedShader dragonfly$insert(ShaderParser.ParsedShader shader, @Local(argsOnly = true) ShaderType type) {
		return SodiumLight.insert(shader, type);
	}
}
