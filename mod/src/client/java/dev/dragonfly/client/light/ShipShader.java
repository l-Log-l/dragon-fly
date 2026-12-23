package dev.dragonfly.client.light;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.TextureFormat;
import dev.dragonfly.DragonFly;
import java.util.ArrayList;
import java.util.EnumMap;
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
	/** Наша вставка: до черты — перед {@code main} игры, после — в конец. */
	private static final Identifier INSERT = DragonFly.id("core/light");
	private static final Pattern MAIN = Pattern.compile("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)"), LINE = Pattern.compile("(?m)^//---.*$"), COMMENT = Pattern.compile("//.*");

	/** Воду, водоросли и кувшинки мира эти конвейеры внутри корпуса не рисуют. */
	private static final Map<ChunkSectionLayer, RenderPipeline> PIPELINES = new EnumMap<>(ChunkSectionLayer.class);
	/** Для непрозрачного слоя, когда вокруг корпуса лава: остальное время проверять каждую его точку незачем. */
	private static final RenderPipeline MOLTEN = like(ChunkSectionLayer.SOLID.pipeline(), "pipeline/molten", true);

	static {
		for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
			PIPELINES.put(layer, like(layer.pipeline(), "pipeline/" + layer.label(), layer == ChunkSectionLayer.CUTOUT || layer == ChunkSectionLayer.TRANSLUCENT));
		}
	}

	private ShipShader() {
	}

	/** Такой же конвейер, но с нашим шейдером. {@code hold} — вырезать мир там, где корпус. */
	private static RenderPipeline like(RenderPipeline game, String name, boolean hold) {
		List<RenderPipeline.UniformDescription> uniforms = new ArrayList<>(game.getUniforms());
		uniforms.add(new RenderPipeline.UniformDescription(SHIPS, UniformType.UNIFORM_BUFFER));
		uniforms.add(new RenderPipeline.UniformDescription(Shine.SECTION, UniformType.UNIFORM_BUFFER));
		uniforms.add(new RenderPipeline.UniformDescription(LIGHT, TextureFormat.RGBA8));
		ShaderDefines defines = hold ? game.getShaderDefines().withOverrides(ShaderDefines.builder().define("DRAGONFLY_HOLD").build()) : game.getShaderDefines();
		return RenderPipeline.builder(new RenderPipeline.Snippet(Optional.of(SHADER), Optional.of(SHADER), Optional.of(defines), Optional.of(game.getSamplers()), Optional.of(uniforms),
				game.getBlendFunction(), Optional.of(game.getDepthTestFunction()), Optional.of(game.getPolygonMode()), Optional.of(game.isCull()), Optional.of(game.isWriteColor()),
				Optional.of(game.isWriteAlpha()), Optional.of(game.isWriteDepth()), Optional.of(game.getColorLogic()), Optional.of(game.getVertexFormat()), Optional.of(game.getVertexFormatMode())))
				.withDepthBias(game.getDepthBiasScaleFactor(), game.getDepthBiasConstant()).withLocation(DragonFly.id(name)).build();
	}

	/** @param molten есть ли вокруг какого-нибудь корпуса непрозрачная жидкость */
	static RenderPipeline of(ChunkSectionLayer layer, boolean molten) {
		return molten && layer == ChunkSectionLayer.SOLID ? MOLTEN : PIPELINES.get(layer);
	}

	/** Собрался ли он на этой видеокарте и с этими ресурс-паками. Нет — конструкции рисуются шейдером игры, без света мира. */
	public static boolean works() {
		boolean good = RenderSystem.getDevice().precompilePipeline(MOLTEN).isValid();
		for (RenderPipeline pipeline : PIPELINES.values()) {
			good &= RenderSystem.getDevice().precompilePipeline(pipeline).isValid();
		}
		return good;
	}

	/** Текст нашего шейдера; {@code null} — спрашивают не о нём или вставить некуда. */
	public static @Nullable String source(Identifier id, ShaderType type, BiFunction<Identifier, ShaderType, @Nullable String> sources) {
		if (!id.equals(SHADER)) {
			return null;
		}
		RenderPipeline game = ChunkSectionLayer.SOLID.pipeline();
		String world = sources.apply(type == ShaderType.VERTEX ? game.getVertexShader() : game.getFragmentShader(), type);
		String insert = sources.apply(INSERT, type);
		Matcher main = world == null ? null : MAIN.matcher(world);
		if (insert == null || main == null || !main.find()) {
			LOG.error("В шейдер мира ({}) не вставить свет конструкций: в нём нет main", type.getName());
			return null;
		}
		String[] halves = LINE.split(insert, 2);
		return world.substring(0, main.start()) + clean(halves[0]) + world.substring(main.start()) + clean(halves[1]);
	}

	/** Русские буквы не все видеокарты терпят даже в комментариях. */
	private static String clean(String text) {
		return COMMENT.matcher(text).replaceAll("") + '\n';
	}
}
