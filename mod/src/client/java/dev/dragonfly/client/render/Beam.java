package dev.dragonfly.client.render;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.iris.ShaderPack;
import java.util.List;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Луч грави-пушки: ток аметиста от дула к ноше. Квадратная трубка, как у маяка, — яркая сердцевина и прозрачная оболочка, — только
 * гибкая: отставшая ноша его изгибает, а натянутый он дрожит. За препятствием его видно бледно, чтобы ношу не потерять.
 */
public final class Beam {
	/**
	 * Один луч; всё — от глаза камеры.
	 *
	 * @param from   дуло
	 * @param aim    где ноша была бы, если бы не отставала
	 * @param to     за что её держат
	 * @param strain насколько он натянут, от 0 до 1
	 * @param age    сколько тиков он светит: вылетает он из дула не мгновенно
	 */
	public record Ray(Vec3 from, Vec3 aim, Vec3 to, double strain, double age) {
	}

	/** Полтолщины сердцевины и оболочки, блоков, и тоньше скольких точек экрана они не бывают: вдали луч иначе рябил бы. */
	private static final double CORE = 1 / 40.0, SHELL = 1 / 14.0, CORE_PIXELS = 0.8, SHELL_PIXELS = 1.8;
	/** За столько тиков он долетает до ноши. */
	private static final double FLIES = 3;
	/** На столько блоков перед ношей он расходится, как присоска. */
	private static final double CUP = 0.5;
	/** Во столько раз место вдоль луча больше, чем в вершине: туда помещаются только целые числа. */
	private static final int PLACES = 64;
	private static final Identifier AMETHYST = Identifier.withDefaultNamespace("block/amethyst_block");

	private static final RenderPipeline SEEN = pipeline("beam").withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST).build();
	private static final RenderPipeline BEHIND = pipeline("beam_behind").withShaderDefine("DRAGONFLY_BEHIND").withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST).build();
	private static final List<RenderType> PASSES = List.of(RenderType.create("dragonfly_beam_behind", setup(BEHIND).createRenderSetup()), RenderType.create("dragonfly_beam", setup(SEEN).createRenderSetup()));

	private Beam() {
	}

	private static RenderPipeline.Builder pipeline(String name) {
		// цвет прибавляется целиком, а то, что позади, гаснет лишь отчасти: и свет, и плёнка за один раз, без сортировки
		RenderPipeline.Builder pipeline = RenderPipeline.builder().withLocation(DragonFly.id("pipeline/" + name)).withVertexShader(DragonFly.id("core/beam"))
				.withFragmentShader(DragonFly.id("core/beam")).withSampler("Sampler0").withVertexFormat(DefaultVertexFormat.BLOCK, VertexFormat.Mode.QUADS)
				.withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA).withCull(true).withDepthWrite(false);
		for (String uniform : new String[] {"DynamicTransforms", "Projection", "Fog", "Globals"}) {
			pipeline.withUniform(uniform, UniformType.UNIFORM_BUFFER);
		}
		return pipeline;
	}

	private static RenderSetup.RenderSetupBuilder setup(RenderPipeline pipeline) {
		return RenderSetup.builder(pipeline).withTexture("Sampler0", TextureAtlas.LOCATION_BLOCKS, () -> RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true))
				.setTextureTransform(new TextureTransform("dragonfly_amethyst", () -> GlueFilm.sprite(AMETHYST)));
	}

	/** Собирает шейдер заранее, вместе с остальными. */
	public static void prepare() {
		RenderSystem.getDevice().precompilePipeline(SEEN);
		RenderSystem.getDevice().precompilePipeline(BEHIND);
		if (ShaderPack.possible()) {
			Pack.prepare();
		}
	}

	/**
	 * С шейдер-паком это надо делать вместе с существами, а без него — после всего прозрачного.
	 *
	 * @param now   который тик
	 * @param pixel сколько блоков закрывает точка экрана, если до неё блок
	 */
	public static void draw(List<Ray> rays, double now, double pixel) {
		if (ShaderPack.on()) {
			Pack.draw(rays, now, pixel);
			Overlay.draw(() -> draw(Pack.BEHIND, rays, now, pixel));
			return;
		}
		for (RenderType pass : PASSES) {
			draw(pass, rays, now, pixel);
		}
	}

	private static void draw(RenderType pass, List<Ray> rays, double now, double pixel) {
		BufferBuilder to = Tesselator.getInstance().begin(pass.mode(), pass.format());
		for (Ray ray : rays) {
			stretch(ray, now, pixel, (at, face, end, along, length, core) -> skin(at, face, end, along, core, to).setColor(-1).setUv2(places(along), places(length - along)));
		}
		pass.draw(to.buildOrThrow());
	}

	/** Угол грани: место, кусок аметиста на нём и сердцевина ли это. */
	private static VertexConsumer skin(Vec3 at, int face, int end, double along, boolean core, BufferBuilder to) {
		return to.addVertex((float) at.x, (float) at.y, (float) at.z).setUv((face * 5 + end * 2) / 16f, (float) along).setNormal(core ? 1 : 0, 0, 0);
	}

	/**
	 * Луч при шейдер-паке. Наш шейдер рисует развёртку луча на холсте, у каждого — свою полосу, а в мир идёт такая же трубка с этой картинкой,
	 * и рисуют её тем же, чем игра рисует маяк, и тогда же, до всего прозрачного: такой её пак и освещает. Прозрачное иные паки в этот миг
	 * отбрасывают, поэтому сердцевина плотная.
	 */
	private static final class Pack {
		/** Полоса — это сердцевина и оболочка, у каждой четыре грани по две точки. Вдоль — по 16 точек на блок, а у самых длинных меньше. */
		private static final int WIDE = 256, HIGH = 2048, STRIP = 16, OUTER = 8, DENSE = 16;
		/** Место поперёк полосы всегда чётное, а вдоль нужны и доли точки: в вершине оно целое. */
		private static final int ACROSS = 2, PARTS = 8;
		private static final Canvas CANVAS = new Canvas("beam", WIDE, HIGH);

		private static final RenderPipeline INK = pipeline("beam_canvas").withShaderDefine("DRAGONFLY_CANVAS").withShaderDefine("DRAGONFLY_WIDE", (float) WIDE / ACROSS).withShaderDefine("DRAGONFLY_HIGH", (float) HIGH * PARTS)
				.withoutBlend().withCull(false).withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).build();
		private static final RenderPipeline BEHIND_HAND = Overlay.pastHand(pipeline("beam_behind_hand").withShaderDefine("DRAGONFLY_BEHIND").withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST)).build();
		private static final RenderType SHEET = RenderType.create("dragonfly_beam_canvas", setup(INK).setOutputTarget(CANVAS.target).createRenderSetup());
		private static final RenderType SOLID = RenderTypes.beaconBeam(CANVAS.id, false), CLEAR = RenderTypes.beaconBeam(CANVAS.id, true);
		static final RenderType BEHIND = RenderType.create("dragonfly_beam_behind_hand", setup(BEHIND_HAND).withTexture("DepthSampler", SceneDepth.ID).createRenderSetup());
		/** Память под сердцевины и оболочки: пишутся они вместе с холстом. */
		private static final ByteBufferBuilder CORES = new ByteBufferBuilder(1 << 16), SHELLS = new ByteBufferBuilder(1 << 16);

		static void prepare() {
			RenderSystem.getDevice().precompilePipeline(INK);
			RenderSystem.getDevice().precompilePipeline(BEHIND_HAND);
		}

		static void draw(List<Ray> rays, double now, double pixel) {
			CANVAS.open();
			BufferBuilder[] sheet = new BufferBuilder[1];
			ShaderPack.own(() -> sheet[0] = Tesselator.getInstance().begin(SHEET.mode(), SHEET.format()));
			BufferBuilder solid = new BufferBuilder(CORES, SOLID.mode(), SOLID.format()), clear = new BufferBuilder(SHELLS, CLEAR.mode(), CLEAR.format());
			for (int i = 0; i < Math.min(rays.size(), WIDE / STRIP); i++) {
				int strip = i * STRIP;
				stretch(rays.get(i), now, pixel, (at, face, end, along, length, core) -> {
					int x = strip + (core ? 0 : OUTER) + (face + end) * 2;
					double y = along * Math.min(DENSE, (HIGH - 1) / length);
					skin(at, face, end, along, core, sheet[0]).setColor(x / ACROSS, 0, 0, 255).setUv2(places(along), (int) Math.round(y * PARTS));
					(core ? solid : clear).addVertex((float) at.x, (float) at.y, (float) at.z).setColor(-1).setUv((float) x / WIDE, (float) (y / HIGH)).setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0);
				});
			}
			ShaderPack.own(() -> SHEET.draw(sheet[0].buildOrThrow()));
			SOLID.draw(solid.buildOrThrow());
			CLEAR.draw(clear.buildOrThrow());
		}
	}

	/** Куда идут углы граней. */
	private interface Pen {
		/**
		 * @param face   которая из четырёх граней
		 * @param end    какой у неё край: 0 или 1
		 * @param along  сколько блоков от дула
		 * @param length сколько их во всём луче
		 */
		void corner(Vec3 at, int face, int end, double along, double length, boolean core);
	}

	private static void stretch(Ray ray, double now, double pixel, Pen to) {
		Vec3 span = ray.to.subtract(ray.from), way = span.normalize();
		double length = span.length();
		int parts = Mth.clamp(Mth.ceil(length * 2), 8, 48);
		// выходит он туда, куда смотрит пушка, а приходит к ноше, где бы она ни отстала
		Vec3 bend = ray.from.lerp(ray.aim, 0.5);
		Vec3 side = way.cross(Math.abs(way.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0)).normalize(), up = side.cross(way);
		double grown = Math.min(1, Math.max(ray.age, 0.2) / FLIES), sway = 0.01 + 0.07 * ray.strain;
		Vec3[] spine = new Vec3[parts + 1];
		double[] along = new double[parts + 1];
		for (int i = 0; i <= parts; i++) {
			double t = grown * i / parts, loose = Math.sin(Math.PI * t) * sway;
			spine[i] = ray.from.lerp(bend, t).lerp(bend.lerp(ray.to, t), t).add(side.scale(loose * Math.sin(9.4 * t - 0.9 * now))).add(up.scale(loose * Math.cos(15.7 * t + 1.3 * now)));
			along[i] = i == 0 ? 0 : along[i - 1] + spine[i].distanceTo(spine[i - 1]);
		}
		// рамка идёт вдоль него, не закручиваясь: каждая следующая — прежняя, повёрнутая ровно настолько, насколько повернул он сам
		Vec3[] sides = new Vec3[parts + 1], ups = new Vec3[parts + 1];
		for (int i = 0; i <= parts; i++) {
			Vec3 on = spine[Math.min(i + 1, parts)].subtract(spine[Math.max(i - 1, 0)]).normalize();
			side = side.subtract(on.scale(side.dot(on))).normalize();
			sides[i] = side;
			ups[i] = side.cross(on);
		}
		tube(spine, sides, ups, along, CORE, CORE_PIXELS * pixel, true, to);
		tube(spine, sides, ups, along, SHELL, SHELL_PIXELS * pixel, false, to);
	}

	private static void tube(Vec3[] spine, Vec3[] sides, Vec3[] ups, double[] along, double thick, double least, boolean core, Pen to) {
		int last = spine.length - 1;
		double length = along[last];
		double[] wide = new double[last + 1];
		for (int i = 0; i <= last; i++) {
			double cup = Mth.clamp(1 - (length - along[i]) / CUP, 0, 1);
			wide[i] = Math.max(thick * (1 + (core ? 0.4 : 1.2) * cup * cup), least * spine[i].length());
		}
		for (int i = 0; i < last; i++) {
			for (int face = 0; face < 4; face++) {
				for (int corner = 0; corner < 4; corner++) {
					// снаружи грань обходят против часовой стрелки
					int at = corner < 2 ? i + 1 : i, end = corner == 1 || corner == 2 ? 1 : 0, edge = face + end;
					double x = (edge & 3) == 0 || (edge & 3) == 3 ? wide[at] : -wide[at], y = (edge & 3) < 2 ? wide[at] : -wide[at];
					to.corner(spine[at].add(sides[at].scale(x)).add(ups[at].scale(y)), face, end, along[at], length, core);
				}
			}
		}
	}

	private static int places(double blocks) {
		return (int) Math.min(blocks * PLACES, Short.MAX_VALUE);
	}
}
