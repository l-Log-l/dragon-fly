package dev.dragonfly.client.light;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.Ripple;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Шейдер для конструкций и для мира рядом с ними. Это шейдер мира самой игры, в который вставлены наш свет и маска воды: своей копии
 * у мода нет, поэтому и ресурс-паки, которые его меняют, действуют на конструкции так же, как на мир.
 */
public final class ShipShader {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/light");
	static final String SHIPS = "DragonflyShips", LIGHT = "DragonflyLight";

	/** Шейдер, которого нет в ресурсах: его текст собирает {@link #source}. */
	private static final Identifier SHADER = DragonFly.id("core/terrain");
	/** Наши вставки в шейдер мира игры и в шейдер мира Sodium: до черты — перед {@code main}, после — в конец. */
	private static final Identifier INSERT = DragonFly.id("core/light");
	public static final Identifier SODIUM = DragonFly.id("core/sodium");
	private static final Pattern MAIN = Pattern.compile("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)"), LINE = Pattern.compile("(?m)^//---.*$"), COMMENT = Pattern.compile("//.*");

	/**
	 * Каким слой рисуется в этом кадре. Каждый вид — отдельный конвейер, а не ветка в шейдере: так за волну и трюм платят только те кадры,
	 * где они есть.
	 *
	 * @param hold чего из этого слоя мира не видно внутри корпуса: {@link ShipLight#FLUID жидкости}, а её среди непрозрачного ищут, только пока
	 *             вокруг лава, или {@link ShipLight#SOFT водорослей и травы}; 0 — видно всё
	 * @param wave идёт ли по какой-нибудь конструкции {@link Ripple волна}
	 */
	private record Kind(ChunkSectionLayer layer, int hold, boolean wave) {
	}

	private static final Map<Kind, RenderPipeline> PIPELINES = new HashMap<>();

	static {
		for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
			for (boolean wave : new boolean[] {false, true}) {
				for (boolean molten : new boolean[] {false, true}) {
					PIPELINES.computeIfAbsent(kind(layer, molten, wave), ShipShader::pipeline);
				}
			}
		}
	}

	private ShipShader() {
	}

	private static Kind kind(ChunkSectionLayer layer, boolean molten, boolean wave) {
		int hold = switch (layer) {
			case CUTOUT -> ShipLight.SOFT;
			case TRANSLUCENT -> ShipLight.FLUID;
			case SOLID -> molten ? ShipLight.FLUID : 0;
			default -> 0;
		};
		return new Kind(layer, hold, wave);
	}

	/** Такой же конвейер, как у игры, но с нашим шейдером. */
	private static RenderPipeline pipeline(Kind kind) {
		RenderPipeline game = kind.layer.pipeline();
		ShaderDefines.Builder ours = ShaderDefines.builder();
		if (kind.hold != 0) {
			ours.define("DRAGONFLY_HOLD", kind.hold);
			ours.define("DRAGONFLY_FLUID", ShipLight.FLUID);
		}
		if (kind.wave) {
			ours.define("DRAGONFLY_WAVE");
			Ripple.numbers().forEach((name, value) -> ours.define(name, value.floatValue()));
		}
		List<RenderPipeline.UniformDescription> uniforms = new ArrayList<>(game.getUniforms());
		uniforms.add(new RenderPipeline.UniformDescription(SHIPS, UniformType.UNIFORM_BUFFER));
		uniforms.add(new RenderPipeline.UniformDescription(Shine.SECTION, UniformType.UNIFORM_BUFFER));
		uniforms.add(new RenderPipeline.UniformDescription(LIGHT, TextureFormat.RGBA8));
		ShaderDefines defines = game.getShaderDefines().withOverrides(ours.build());
		String name = "pipeline/" + kind.layer.label() + (kind.hold != 0 ? "_hold" : "") + (kind.wave ? "_wave" : "");
		return RenderPipeline.builder(new RenderPipeline.Snippet(Optional.of(SHADER), Optional.of(SHADER), Optional.of(defines), Optional.of(game.getSamplers()), Optional.of(uniforms),
				game.getBlendFunction(), Optional.of(game.getDepthTestFunction()), Optional.of(game.getPolygonMode()), Optional.of(game.isCull()), Optional.of(game.isWriteColor()),
				Optional.of(game.isWriteAlpha()), Optional.of(game.isWriteDepth()), Optional.of(game.getColorLogic()), Optional.of(game.getVertexFormat()), Optional.of(game.getVertexFormatMode())))
				.withDepthBias(game.getDepthBiasScaleFactor(), game.getDepthBiasConstant()).withLocation(DragonFly.id(name)).build();
	}

	/** @param molten есть ли вокруг какого-нибудь корпуса непрозрачная жидкость */
	static RenderPipeline of(ChunkSectionLayer layer, boolean molten, boolean wave) {
		return PIPELINES.get(kind(layer, molten, wave));
	}

	/** Собрался ли он на этой видеокарте и с этими ресурс-паками. Нет — конструкции рисуются шейдером игры, без света мира. */
	public static boolean works() {
		return compiled(false);
	}

	/** Собрался ли он и для волны. Нет — корабли появляются и садятся без неё. */
	public static boolean waves() {
		return compiled(true);
	}

	private static boolean compiled(boolean wave) {
		boolean good = true;
		for (Map.Entry<Kind, RenderPipeline> one : PIPELINES.entrySet()) {
			good &= one.getKey().wave != wave || RenderSystem.getDevice().precompilePipeline(one.getValue()).isValid();
		}
		return good;
	}

	/**
	 * Текст шейдера.
	 *
	 * @param known что нашлось в ресурсах
	 * @return {@code null} — такого нет, или вставить наш свет некуда
	 */
	public static @Nullable String source(Identifier id, ShaderType type, @Nullable String known, BiFunction<Identifier, ShaderType, @Nullable String> sources) {
		if (!id.getNamespace().equals(DragonFly.ID) || id.equals(INSERT) || id.equals(SODIUM)) {
			return known;
		}
		if (!id.equals(SHADER)) {
			return known == null ? null : clean(known);
		}
		RenderPipeline game = ChunkSectionLayer.SOLID.pipeline();
		String world = sources.apply(type == ShaderType.VERTEX ? game.getVertexShader() : game.getFragmentShader(), type);
		return insert(world, sources.apply(INSERT, type), type.getName());
	}

	/** Вставляет в шейдер мира наш свет. {@code null} — некуда. */
	public static @Nullable String insert(@Nullable String world, @Nullable String insert, String type) {
		Matcher main = world == null ? null : MAIN.matcher(world);
		if (insert == null || main == null || !main.find()) {
			LOG.error("В шейдер мира ({}) не вставить свет конструкций: в нём нет main", type);
			return null;
		}
		String[] halves = LINE.split(insert, 2);
		return world.substring(0, main.start()) + '\n' + clean(halves[0]) + world.substring(main.start()) + (halves.length < 2 ? "" : '\n' + clean(halves[1]));
	}

	/** Русские буквы не все видеокарты терпят даже в комментариях. */
	private static String clean(String text) {
		return COMMENT.matcher(text).replaceAll("") + '\n';
	}
}
