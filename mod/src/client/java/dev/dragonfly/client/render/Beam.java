package dev.dragonfly.client.render;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.DragonFly;
import java.util.List;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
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
	private static final List<RenderType> PASSES = List.of(type("dragonfly_beam_behind", BEHIND), type("dragonfly_beam", SEEN));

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

	private static RenderType type(String name, RenderPipeline pipeline) {
		return RenderType.create(name, RenderSetup.builder(pipeline).withTexture("Sampler0", TextureAtlas.LOCATION_BLOCKS, () -> RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true))
				.setTextureTransform(new TextureTransform("dragonfly_amethyst", () -> GlueFilm.sprite(AMETHYST))).createRenderSetup());
	}

	/** Собирает шейдер заранее, вместе с остальными. */
	public static void prepare() {
		RenderSystem.getDevice().precompilePipeline(SEEN);
		RenderSystem.getDevice().precompilePipeline(BEHIND);
	}

	/**
	 * @param now   который тик
	 * @param pixel сколько блоков закрывает точка экрана, если до неё блок
	 */
	public static void draw(List<Ray> rays, double now, double pixel) {
		for (RenderType pass : PASSES) {
			BufferBuilder to = Tesselator.getInstance().begin(pass.mode(), pass.format());
			for (Ray ray : rays) {
				stretch(ray, now, pixel, to);
			}
			pass.draw(to.buildOrThrow());
		}
	}

	private static void stretch(Ray ray, double now, double pixel, BufferBuilder to) {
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

	private static void tube(Vec3[] spine, Vec3[] sides, Vec3[] ups, double[] along, double thick, double least, boolean core, BufferBuilder to) {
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
					int at = corner < 2 ? i + 1 : i, edge = face + (corner == 1 || corner == 2 ? 1 : 0);
					double x = (edge & 3) == 0 || (edge & 3) == 3 ? wide[at] : -wide[at], y = (edge & 3) < 2 ? wide[at] : -wide[at];
					Vec3 place = spine[at].add(sides[at].scale(x)).add(ups[at].scale(y));
					to.addVertex((float) place.x, (float) place.y, (float) place.z).setColor(255, 255, 255, 255).setUv((face * 5 + (edge - face) * 2) / 16f, (float) along[at])
							.setUv2(places(along[at]), places(length - along[at])).setNormal(core ? 1 : 0, 0, 0);
				}
			}
		}
	}

	private static int places(double blocks) {
		return (int) Math.min(blocks * PLACES, Short.MAX_VALUE);
	}
}
