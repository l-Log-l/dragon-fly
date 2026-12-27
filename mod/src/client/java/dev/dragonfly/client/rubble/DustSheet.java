package dev.dragonfly.client.rubble;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.render.Canvas;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;

/**
 * Пыль при шейдер-паке. Наш шейдер рисует каждый клуб в свою клетку {@link Canvas холста}, а в мир ложатся обычные частицы с этими картинками:
 * солнце, тень, туман и цвет неба накладывает на них сам пак.
 */
final class DustSheet implements Ink {
	/**
	 * Сторона холста, точек. Уже 1100 он быть не может: по ширине картинки Complementary узнаёт частицы самой игры и красит их по-своему.
	 */
	static final int SIDE = 2048;
	/** Клетки бывают трёх величин — в 16, 32 и 64 точки, — и каждая делится на четыре поменьше. Самых крупных на холсте столько. */
	private static final int UNIT = 16, LARGEST = 2, WHOLE = (SIDE / (UNIT << LARGEST)) * (SIDE / (UNIT << LARGEST));
	private static final Canvas CANVAS = new Canvas("dust", SIDE, SIDE);

	/** Как прозрачные частицы самой игры, но без глубины. Рисовать этим шейдером некому: его заменяет пак. */
	private static final RenderPipeline CLOUDS = RenderPipeline.builder().withLocation(DragonFly.id("pipeline/dust_clouds")).withVertexShader("core/particle").withFragmentShader("core/particle")
			.withSampler("Sampler0").withSampler("Sampler2").withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).withUniform("Projection", UniformType.UNIFORM_BUFFER)
			.withUniform("Fog", UniformType.UNIFORM_BUFFER).withVertexFormat(DefaultVertexFormat.PARTICLE, VertexFormat.Mode.QUADS).withBlend(BlendFunction.TRANSLUCENT).withCull(false).withDepthWrite(false).build();
	private static final RenderType WORLD = RenderType.create("dragonfly_dust_clouds", RenderSetup.builder(CLOUDS).withTexture("Sampler0", CANVAS.id).useLightmap().createRenderSetup());

	/** Память под обе сетки: она одна на все кадры. */
	private static final ByteBufferBuilder SHEETS = new ByteBufferBuilder(1 << 17), WORLDS = new ByteBufferBuilder(1 << 17);

	static {
		ShaderPack.lend(CLOUDS, RenderPipelines.TRANSLUCENT_PARTICLE);
	}

	private final RenderType ink;
	/** Клубы на холсте и они же в мире. */
	private final BufferBuilder[] sheet = new BufferBuilder[1];
	private final BufferBuilder world;
	/** Где следующая свободная клетка каждой величины и сколько их подряд. Счёт идёт в мелких, по кривой Мортона: четверти клетки лежат рядом. */
	private final int[] free = new int[LARGEST + 1], left = new int[LARGEST + 1];
	private int taken;
	/** Клетка нынешней грани: величина и место; −1 — ей не хватило холста. */
	private int size, place;

	/** @param ink наш шейдер пыли, который рисует на холсте */
	DustSheet(RenderType ink) {
		this.ink = ink;
		CANVAS.open();
		ShaderPack.own(() -> sheet[0] = new BufferBuilder(SHEETS, ink.mode(), ink.format()));
		world = new BufferBuilder(WORLDS, WORLD.mode(), WORLD.format());
	}

	/** @return наш шейдер пыли, но на холст */
	static RenderType type(RenderSetup.RenderSetupBuilder ink) {
		return RenderType.create("dragonfly_dust_canvas", ink.setOutputTarget(CANVAS.target).createRenderSetup());
	}

	/** Следующая свободная клетка этой величины; −1 — холст кончился. */
	private int cell(int size) {
		if (left[size] == 0) {
			int whole = size == LARGEST ? taken < WHOLE ? taken++ << 2 * LARGEST : -1 : cell(size + 1);
			if (whole < 0) {
				return -1;
			}
			free[size] = whole;
			left[size] = size == LARGEST ? 1 : 4;
		}
		left[size]--;
		int cell = free[size];
		free[size] += 1 << 2 * size;
		return cell;
	}

	@Override
	public void next(float pixels, boolean fine) {
		// у мелкого клуба точки вдвое крупнее, и больше клетка ему ничего не даст
		size = pixels <= UNIT ? 0 : pixels <= 2 * UNIT || !fine ? 1 : LARGEST;
		int cell = cell(size);
		place = cell < 0 ? -1 : Integer.compress(cell, 0x55555555) | Integer.compress(cell, 0xaaaaaaaa) << 7;
	}

	/** Где на холсте этот угол нынешней клетки, от 0 до 1; чуть внутрь, чтобы не задеть соседнюю. */
	private float along(int shift, boolean end) {
		return ((place >> shift & 127) * UNIT + (end ? (UNIT << size) - 0.5f : 0.5f)) / SIDE;
	}

	@Override
	public void corner(int corner, float x, float y, float z, int color, float u, float v, int frame, int marks, int light, float normalX, float normalY, float normalZ) {
		if (place >= 0) {
			sheet[0].addVertex(x, y, z).setColor(color).setUv(u, v).setUv1(frame, marks).setUv2(place | size << 14, light >>> 16).setNormal(normalX, normalY, normalZ);
			world.addVertex(x, y, z).setUv(along(0, corner == 1 || corner == 2), along(7, corner > 1)).setColor(-1).setLight(light);
		}
	}

	@Override
	public void draw() {
		ShaderPack.own(() -> draw(ink, sheet[0]));
		draw(WORLD, world);
	}

	private static void draw(RenderType type, BufferBuilder from) {
		MeshData quads = from.build();
		if (quads != null) {
			type.draw(quads);
		}
	}
}
