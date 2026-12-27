package dev.dragonfly.client.iris.mixin;

import com.google.common.collect.ImmutableSet;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.iris.PackShader;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.light.Shine;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import net.caffeinemc.mods.sodium.client.gl.shader.GlShader;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.irisshaders.iris.gl.blending.AlphaTest;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.SodiumPrograms;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.uniforms.custom.CustomUniforms;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Шейдеры, которыми шейдер-пак рисует мир у Sodium. */
@Mixin(value = SodiumPrograms.class, remap = false)
abstract class SodiumProgramsMixin {
	/** Тексты той программы, которую собирают сейчас. */
	@Unique
	private Map<PatchShaderType, String> dragonfly$theirs;
	/** Чем рисовать камень и лаву, пока лава рядом с каким-нибудь корпусом: внутри него её не видно. */
	@Unique
	private @Nullable GlProgram<ChunkShaderInterface> dragonfly$dry;

	@Shadow
	private Map<PatchShaderType, GlShader> createGlShaders(String name, Map<PatchShaderType, String> texts) {
		throw new AssertionError();
	}

	/** Собирать их ещё рано: сначала туда вставят своё. */
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/pipeline/programs/SodiumPrograms;createGlShaders(Ljava/lang/String;Ljava/util/Map;)Ljava/util/Map;"))
	private Map<PatchShaderType, GlShader> dragonfly$wait(SodiumPrograms programs, String name, Map<PatchShaderType, String> texts, Operation<Map<PatchShaderType, GlShader>> original) {
		dragonfly$theirs = texts;
		return Map.of();
	}

	@WrapOperation(method = "<init>", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/pipeline/programs/SodiumPrograms;createShader(Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;Lnet/irisshaders/iris/pipeline/programs/SodiumPrograms$Pass;Lnet/irisshaders/iris/shaderpack/programs/ProgramSource;Lnet/irisshaders/iris/gl/blending/AlphaTest;Lnet/irisshaders/iris/uniforms/custom/CustomUniforms;Ljava/util/function/Supplier;Ljava/util/Map;)Lnet/caffeinemc/mods/sodium/client/gl/shader/GlProgram;"))
	private GlProgram<ChunkShaderInterface> dragonfly$insert(SodiumPrograms programs, IrisRenderingPipeline pipeline, SodiumPrograms.Pass pass, ProgramSource source, AlphaTest test, CustomUniforms uniforms,
			Supplier<ImmutableSet<Integer>> flips, Map<PatchShaderType, GlShader> none, Operation<GlProgram<ChunkShaderInterface>> original) {
		String name = pass.name().toLowerCase(Locale.ROOT);
		Function<Map<PatchShaderType, String>, GlProgram<ChunkShaderInterface>> build = texts -> original.call(programs, pipeline, pass, source, test, uniforms, flips, createGlShaders(name, texts));
		if (pass == SodiumPrograms.Pass.TERRAIN) {
			dragonfly$dry = dragonfly$first(name, PackShader.dry(dragonfly$theirs), build);
		}
		GlProgram<ChunkShaderInterface> ours = dragonfly$first(name, PackShader.ours(pass, dragonfly$theirs), build);
		return ours != null ? ours : build.apply(dragonfly$theirs);
	}

	/** Не всякая видеокарта соберёт и не всякий пак потерпит всё, что мы вставили бы: тогда вставляют меньше, а в крайнем случае ничего. */
	@Unique
	private static @Nullable GlProgram<ChunkShaderInterface> dragonfly$first(String name, List<Map<PatchShaderType, String>> all, Function<Map<PatchShaderType, String>, GlProgram<ChunkShaderInterface>> build) {
		for (Map<PatchShaderType, String> texts : all) {
			try {
				return build.apply(texts);
			} catch (RuntimeException problem) {
				LoggerFactory.getLogger("dragonfly/light").warn("В шейдер {} из пака наш свет не вставился: {}", name, problem.getMessage());
			}
		}
		return null;
	}

	@ModifyReturnValue(method = "getProgram", at = @At("RETURN"))
	private GlProgram<ChunkShaderInterface> dragonfly$noLava(GlProgram<ChunkShaderInterface> usual, @Local(argsOnly = true) TerrainRenderPass pass) {
		return dragonfly$dry != null && pass == DefaultTerrainRenderPasses.SOLID && Shine.glows() && Shine.get().molten() && !ShaderPack.shadows() ? dragonfly$dry : usual;
	}
}
