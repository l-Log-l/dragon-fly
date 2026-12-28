package dev.dragonfly.client.rubble;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.render.SceneDepth;
import dev.dragonfly.client.rubble.Look.Shape;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.client.renderer.state.LevelRenderState;
import net.minecraft.client.renderer.state.SkyRenderState;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Рисует то, что разлетелось. Осколки — вместе с существами, тем же способом, что и они. Всё прозрачное — пыль, стекло, искры — одним
 * проходом, от дальнего к ближнему: иначе ближний клуб просвечивал бы сквозь дальний.
 */
public final class RubbleView {
	/** Пометки у вершины, в одном числе с тем, сколько уже растаяло, и с тем, на сколько четвертей блока мягок край. */
	static final int MIRRORED = 1 << 8, PLAIN = 1 << 9, GLOWS = 1 << 10, SOFT_SHIFT = 11, SOFT_MOST = 15;
	/** Долей в кадре картинки. */
	private static final int PARTS = 256;
	/** Пометка в одном числе с кадром: клуб крупный, и точки у него нужны мельче. */
	private static final int LARGE = 1 << 12;
	/** Мягкость края растёт с клубом, в долях его полуширины. */
	private static final float SOFTNESS = 0.7f;
	/** Больше стольких экранов, положенных друг на друга, пыль не закрашивает: иначе слабая видеокарта захлебнулась бы в первом же облаке. */
	private static final float SCREENS = 14;
	/** С шейдер-паком — не больше стольких: каждую точку он освещает сам, а это куда дороже. */
	private static final float PACK_SCREENS = 7;
	/** За такую долю всех клубов лишний пропадает постепенно. */
	private static final float FADES = 0.15f;
	/** Насколько солнце сильнее луны. */
	private static final float MOON = 0.35f;
	private static final Identifier WHITE = DragonFly.id("textures/effect/white.png");

	private static final RenderPipeline PIPELINE = world("dust").withSampler("Sampler2").withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA).withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST).build();
	/** То же, но на холст: см. {@link DustSheet}. */
	private static final RenderPipeline CANVAS = world("dust_canvas").withShaderDefine("DRAGONFLY_CANVAS", DustSheet.SIDE).withoutBlend().withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).build();
	/** Свет этого кадра: откуда и какого цвета, и куда смотрит глаз. Шейдер получает его на месте матрицы картинки. */
	private static final Matrix4f SKY = new Matrix4f();
	private static final RenderType TYPE = RenderType.create("dragonfly_dust", setup(PIPELINE).useLightmap().createRenderSetup());
	/**
	 * Что видит глаз.
	 *
	 * @param part  доля тика
	 * @param high  тангенс половины угла, под которым он видит всё от верха до низа
	 * @param wide  и от края до края
	 * @param scale сколько точек экрана занимает блок, если до него блок
	 */
	public record Gaze(Vec3 eye, float part, Vector3f ahead, Vector3f right, Vector3f up, float high, float wide, float scale) {
		/** @param turn как он повёрнут; {@code points} — сколько точек в высоту у того, на чём рисуют */
		public static Gaze of(Vec3 eye, float part, Quaternionf turn, float high, float wide, int points) {
			return new Gaze(eye, part, turn.transform(new Vector3f(0, 0, -1)), turn.transform(new Vector3f(1, 0, 0)), turn.transform(new Vector3f(0, 1, 0)), high, wide, points / (2 * high));
		}

		/** Сколько точек займёт такая ширина на таком месте. */
		float pixels(float wide, float x, float y, float z) {
			return wide * scale / Math.max(x * ahead.x + y * ahead.y + z * ahead.z, 0.1f);
		}
	}

	private RubbleView() {
	}

	/** Чем рисуется пыль, где бы она ни летела: шейдер, {@link #picture картинка} и глубина того, что уже нарисовано. */
	public static RenderPipeline.Builder pipeline(String name) {
		return RenderPipeline.builder().withLocation(DragonFly.id("pipeline/" + name)).withVertexShader(DragonFly.id("core/dust")).withFragmentShader(DragonFly.id("core/dust"))
				.withShaderDefine("DRAGONFLY_FRAMES", Puff.FRAMES).withSampler("Sampler0").withSampler("DepthSampler").withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
				.withVertexFormat(DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS).withCull(false).withDepthWrite(false);
	}

	private static RenderPipeline.Builder world(String name) {
		return pipeline(name).withUniform("Projection", UniformType.UNIFORM_BUFFER).withUniform("Fog", UniformType.UNIFORM_BUFFER).withUniform("Globals", UniformType.UNIFORM_BUFFER);
	}

	public static AbstractTexture picture() {
		DustPicture.prepare();
		return Minecraft.getInstance().getTextureManager().getTexture(DustPicture.ID);
	}

	private static RenderSetup.RenderSetupBuilder setup(RenderPipeline pipeline) {
		return RenderSetup.builder(pipeline).withTexture("Sampler0", DustPicture.ID).withTexture("DepthSampler", SceneDepth.ID).setTextureTransform(new TextureTransform("dragonfly_sky", () -> SKY));
	}

	/** Отдельно, чтобы без шейдер-паков холст никто и не заводил. */
	private static final class Pack {
		private static final RenderType INK = DustSheet.type(setup(CANVAS));
	}

	/** Собирает шейдер и читает картинку заранее, вместе с остальными. */
	public static void prepare() {
		RenderSystem.getDevice().precompilePipeline(PIPELINE);
		if (ShaderPack.possible()) {
			RenderSystem.getDevice().precompilePipeline(CANVAS);
		}
		DustPicture.prepare();
		Crumb.forget();
	}

	// осколки

	public static void solid(Rubble rubble, MultiBufferSource to, Vec3 eye, float part) {
		if (ShaderPack.on()) {
			glow(rubble.sparks(), eye, part);
		}
		if (!rubble.chips().isEmpty()) {
			solid(rubble, to.getBuffer(RenderTypes.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS)), eye, part);
		}
	}

	/** Осколки — в чужую сетку; места в ней отсчитаны от глаза. */
	public static void solid(Rubble rubble, VertexConsumer quads, Vec3 eye, float part) {
		Vector3f[] sides = {new Vector3f(), new Vector3f(), new Vector3f()};
		Quaternionf turn = new Quaternionf();
		for (Chip chip : rubble.chips()) {
			if (chip.of.look.shape() != Shape.PLATE) {
				float left = chip.left(part);
				chip.old.nlerp(chip.turn, part, turn);
				turn.transform(sides[0].set(chip.wide * left, 0, 0));
				turn.transform(sides[1].set(0, chip.high * left, 0));
				turn.transform(sides[2].set(0, 0, chip.deep * left));
				box(chip, sides, (float) (Mth.lerp(part, chip.oldX, chip.x) - eye.x), (float) (Mth.lerp(part, chip.oldY, chip.y) - eye.y), (float) (Mth.lerp(part, chip.oldZ, chip.z) - eye.z), quads);
			}
		}
	}

	/** Рисует только те грани коробочки, которые видно: их не больше трёх. */
	private static void box(Chip chip, Vector3f[] sides, float x, float y, float z, VertexConsumer to) {
		float[] sizes = {chip.wide, chip.high, chip.deep};
		TextureAtlasSprite sprite = chip.of.sprite;
		for (int axis = 0; axis < 3; axis++) {
			Vector3f out = sides[axis], along = sides[(axis + 1) % 3], up = sides[(axis + 2) % 3];
			float toward = -(x * out.x + y * out.y + z * out.z), own = out.lengthSquared();
			if (Math.abs(toward) <= own) {
				continue;
			}
			// с другой стороны обходят в другую сторону: иначе она вышла бы изнанкой
			float way = toward > 0 ? 1 : -1, scale = way / Math.max(Mth.sqrt(own), 1e-6f);
			float u0 = sprite.getU(chip.u), u1 = sprite.getU(Math.min(chip.u + 2 * sizes[(axis + 1) % 3], 1)), v0 = sprite.getV(chip.v), v1 = sprite.getV(Math.min(chip.v + 2 * sizes[(axis + 2) % 3], 1));
			for (int corner = 0; corner < 4; corner++) {
				float a = corner == 1 || corner == 2 ? way : -way, b = corner > 1 ? 1 : -1;
				to.addVertex(x + out.x * way + along.x * a + up.x * b, y + out.y * way + along.y * a + up.y * b, z + out.z * way + along.z * a + up.z * b, chip.of.tint,
						a > 0 ? u1 : u0, b > 0 ? v1 : v0, OverlayTexture.NO_OVERLAY, chip.light, out.x * scale, out.y * scale, out.z * scale);
			}
		}
	}

	/**
	 * Искры при шейдер-паке: он рисует их как луч маяка — светящимися и вместе с существами, а пыль ложится уже поверх. Погаснуть наполовину такая
	 * не может, поэтому под конец она тает в размере.
	 */
	private static void glow(List<Spark> sparks, Vec3 eye, float part) {
		if (sparks.isEmpty()) {
			return;
		}
		RenderType type = RenderTypes.beaconBeam(WHITE, false);
		BufferBuilder to = Tesselator.getInstance().begin(type.mode(), type.format());
		for (Spark spark : sparks) {
			int color = ARGB.opaque(spark.color(part));
			streak(spark, eye, part, spark.film(part), (corner, x, y, z) -> to.addVertex(x, y, z).setColor(color).setUv(0.5f, 0.5f).setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0));
		}
		type.draw(to.buildOrThrow());
	}

	// пыль, стекло и искры

	public static void clear(Rubble rubble, LevelRenderState world, float part) {
		if (rubble.size() == 0) {
			return;
		}
		Window window = Minecraft.getInstance().getWindow();
		float high = (float) Math.tan(Math.toRadians(Minecraft.getInstance().options.fov().get()) / 2);
		Gaze gaze = Gaze.of(world.cameraRenderState.pos, part, world.cameraRenderState.orientation, high, high * window.getWidth() / window.getHeight(), window.getHeight());
		boolean pack = ShaderPack.on();
		clear(rubble, gaze, sky(world), pack ? PACK_SCREENS : SCREENS, !pack, () -> !SceneDepth.take() ? null : pack ? new DustSheet(Pack.INK) : new Straight(Tesselator.getInstance().begin(TYPE.mode(), TYPE.format())));
	}

	/**
	 * Всё прозрачное, от дальнего к ближнему.
	 *
	 * @param sun  откуда светит
	 * @param most больше стольких экранов, положенных друг на друга, пыль не закрасит
	 * @param hot  вместе ли с искрами
	 * @param open куда рисовать: спрашивают, только если есть что; {@code null} — некуда
	 */
	public static void clear(Rubble rubble, Gaze gaze, Vector3f sun, float most, boolean hot, Supplier<@Nullable Ink> open) {
		List<Puff> puffs = rubble.puffs();
		List<Chip> chips = rubble.chips();
		List<Spark> sparks = rubble.sparks();
		Vec3 eye = gaze.eye;
		float part = gaze.part, high = gaze.high, wide = gaze.wide;
		long[] order = new long[puffs.size() + sparks.size() + chips.size()];
		int count = 0;
		float screens = 0;
		Vector3f ahead = gaze.ahead;
		for (int i = 0; i < puffs.size(); i++) {
			Puff puff = puffs.get(i);
			float x = (float) (puff.x - eye.x), y = (float) (puff.y - eye.y), z = (float) (puff.z - eye.z), far = x * ahead.x + y * ahead.y + z * ahead.z;
			if (far > 0) {
				order[count++] = key(puff, eye, 0, i);
				// какую часть экрана он закрыл бы: тех, кто сбоку, — не больше настоящей
				float aside = Mth.sqrt(Math.max(x * x + y * y + z * z - far * far, 0)) - puff.size;
				screens += aside > far * Mth.sqrt(high * high + wide * wide) ? 0 : Math.min(puff.size / (far * high), 1) * Math.min(puff.size / (far * wide), 1);
			}
		}
		float keeps = most / Math.max(screens, most);
		for (int i = 0; i < chips.size(); i++) {
			if (chips.get(i).of.look.shape() == Shape.PLATE) {
				order[count++] = key(chips.get(i), eye, 1, i);
			}
		}
		for (int i = 0; i < sparks.size() && hot; i++) {
			order[count++] = key(sparks.get(i), eye, 2, i);
		}
		Ink to = count == 0 ? null : open.get();
		if (to == null) {
			return;
		}
		Arrays.sort(order, 0, count);
		for (int i = 0; i < count; i++) {
			int kind = (int) (order[i] >> 24 & 3), index = (int) (order[i] & 0xffffff);
			switch (kind) {
				case 0 -> puff(puffs.get(index), gaze, keeps, to);
				case 1 -> plate(chips.get(index), gaze, sun, to);
				default -> {
					Spark spark = sparks.get(index);
					int color = ARGB.color(spark.film(part), spark.color(part));
					streak(spark, eye, part, 1, (corner, x, y, z) -> to.corner(corner, x, y, z, color, 0.5f, 0.5f, 0, PLAIN | GLOWS | 1 << SOFT_SHIFT, spark.light, 0, 1, 0));
				}
			}
		}
		to.draw();
	}

	/** Прямо в мир, одной сеткой. */
	private record Straight(BufferBuilder to) implements Ink {
		@Override
		public void next(float pixels, boolean fine) {
		}

		@Override
		public void corner(int corner, float x, float y, float z, int color, float u, float v, int frame, int marks, int light, float normalX, float normalY, float normalZ) {
			to.addVertex(x, y, z).setColor(color).setUv(u, v).setUv1(frame, marks).setLight(light).setNormal(normalX, normalY, normalZ);
		}

		@Override
		public void draw() {
			MeshData quads = to.build();
			if (quads != null) {
				TYPE.draw(quads);
			}
		}
	}

	/** По такому числу дальнее встаёт раньше ближнего, а по нему самому видно, что это. */
	private static long key(Bit bit, Vec3 eye, int kind, int index) {
		float far = (float) eye.distanceToSqr(bit.x, bit.y, bit.z);
		return (long) (Integer.MAX_VALUE - Float.floatToIntBits(far)) << 32 | (long) kind << 24 | index;
	}

	/** Откуда сейчас светит. Ночью это луна, под дождём и там, где неба нет, — ниоткуда. */
	private static Vector3f sky(LevelRenderState world) {
		SkyRenderState sky = world.skyRenderState;
		CameraRenderState camera = world.cameraRenderState;
		boolean day = Mth.cos(sky.sunAngle) > -0.1f;
		float angle = day ? sky.sunAngle : sky.moonAngle, high = Mth.cos(angle);
		float strength = sky.skybox == DimensionType.Skybox.OVERWORLD ? Mth.clamp(high * 5 + 0.5f, 0, 1) * sky.rainBrightness * (day ? 1 : MOON) : 0;
		Vector3f way = new Vector3f(-Mth.sin(angle), high, 0), back = camera.orientation.transform(new Vector3f(0, 0, 1));
		int dusk = sky.sunriseAndSunsetColor;
		float warm = day ? 0.7f * ARGB.alphaFloat(dusk) : 0;
		SKY.set(way.x, way.y, way.z, strength,
				Mth.lerp(warm, 1, ARGB.redFloat(dusk)), Mth.lerp(warm, 0.97f, ARGB.greenFloat(dusk)), Mth.lerp(warm, 0.9f, ARGB.blueFloat(dusk)), 0,
				back.x, back.y, back.z, 0,
				0, 0, 0, 1);
		return way;
	}

	/** @param keeps какой доле клубов есть место на экране */
	private static void puff(Puff puff, Gaze gaze, float keeps, Ink to) {
		float part = gaze.part;
		Vec3 eye = gaze.eye;
		Vector3f right = gaze.right, up = gaze.up;
		float film = puff.film(part) * (keeps == 1 ? 1 : Mth.clamp((keeps * (1 + FADES) - puff.rank) / FADES, 0, 1));
		if (film <= 0) {
			return;
		}
		float x = (float) (Mth.lerp(part, puff.oldX, puff.x) - eye.x), y = (float) (Mth.lerp(part, puff.oldY, puff.y) - eye.y), z = (float) (Mth.lerp(part, puff.oldZ, puff.z) - eye.z);
		float size = Mth.lerp(part, puff.oldSize, puff.size), roll = puff.roll(part), cos = Mth.cos(roll) * (puff.mirrored ? -1 : 1), sin = Mth.sin(roll) * (puff.mirrored ? -1 : 1);
		// у отражённого клуба вправо смотрит левый край
		float ax = right.x * cos + up.x * sin, ay = right.y * cos + up.y * sin, az = right.z * cos + up.z * sin, flip = puff.mirrored ? -1 : 1;
		float bx = (up.x * cos - right.x * sin) * flip, by = (up.y * cos - right.y * sin) * flip, bz = (up.z * cos - right.z * sin) * flip;
		int color = ARGB.color(Math.min(film, 1), puff.color), frame = Math.round((Puff.FRAMES - 1) * (float) Math.pow(puff.gone(part), 0.8) * PARTS) | (puff.large() ? LARGE : 0);
		int marks = Math.round(puff.melts(part) * 255) | (puff.mirrored ? MIRRORED : 0) | Mth.clamp(Math.round(SOFTNESS * size * 4), 1, SOFT_MOST) << SOFT_SHIFT;
		to.next(gaze.pixels(2 * size, x, y, z), puff.large());
		for (int corner = 0; corner < 4; corner++) {
			float a = corner == 1 || corner == 2 ? size : -size, b = corner > 1 ? size : -size;
			to.corner(corner, x + ax * a + bx * b, y + ay * a + by * b, z + az * a + bz * b, color, a > 0 ? 1 : 0, (puff.kind + (b > 0 ? 0 : 1)) / (float) Puff.KINDS, frame, marks, puff.light, ax, ay, az);
		}
	}

	/** Кусок стекла: светлый край, а середина почти не видна, пока он не повернётся к солнцу и не вспыхнет. */
	private static void plate(Chip chip, Gaze gaze, Vector3f sun, Ink to) {
		float part = gaze.part;
		Vec3 eye = gaze.eye;
		float x = (float) (Mth.lerp(part, chip.oldX, chip.x) - eye.x), y = (float) (Mth.lerp(part, chip.oldY, chip.y) - eye.y), z = (float) (Mth.lerp(part, chip.oldZ, chip.z) - eye.z), left = chip.left(part);
		Quaternionf turn = chip.old.nlerp(chip.turn, part, new Quaternionf());
		Vector3f along = turn.transform(new Vector3f(chip.wide * left, 0, 0)), across = turn.transform(new Vector3f(0, 0, chip.deep * left)), out = turn.transform(new Vector3f(0, 1, 0));
		Vector3f half = new Vector3f(-x, -y, -z).normalize().add(sun).normalize();
		float shine = (float) Math.pow(Math.abs(out.dot(half)), 24);
		int color = ARGB.color(0.3f + 0.7f * shine, ARGB.srgbLerp(0.3f + 0.7f * shine, chip.of.dust, 0xffffffff));
		to.next(gaze.pixels(2 * Math.max(chip.wide, chip.deep) * left, x, y, z), false);
		for (int corner = 0; corner < 4; corner++) {
			float a = corner == 1 || corner == 2 ? 1 : -1, b = corner > 1 ? 1 : -0.45f;
			// осколок — не прямоугольник: один угол у него срезан
			float cut = corner == 3 ? 0.35f : 1;
			to.corner(corner, x + along.x * a * cut + across.x * b, y + along.y * a * cut + across.y * b, z + along.z * a * cut + across.z * b, color, a > 0 ? 1 : 0, b > 0 ? 1 : 0, 0, PLAIN | 1 << SOFT_SHIFT, chip.light,
					out.x, out.y, out.z);
		}
	}

	/** Угол искры, от глаза. */
	private interface Point {
		void at(int corner, float x, float y, float z);
	}

	/**
	 * Искра — чёрточка вдоль своего пути: такой её и видит глаз.
	 *
	 * @param left какая доля её осталась
	 */
	private static void streak(Spark spark, Vec3 eye, float part, float left, Point to) {
		float x = (float) (Mth.lerp(part, spark.oldX, spark.x) - eye.x), y = (float) (Mth.lerp(part, spark.oldY, spark.y) - eye.y), z = (float) (Mth.lerp(part, spark.oldZ, spark.z) - eye.z);
		Vector3f tail = new Vector3f((float) spark.wayX, (float) spark.wayY, (float) spark.wayZ).mul(-0.7f * left);
		// вдали она тоньше точки экрана и пропадала бы через раз
		float thick = Math.max(spark.thick, 0.0012f * Mth.sqrt(x * x + y * y + z * z)) * left;
		Vector3f side = new Vector3f(tail).cross(x, y, z);
		side = side.lengthSquared() < 1e-10f ? new Vector3f(thick, 0, 0) : side.normalize(thick);
		for (int corner = 0; corner < 4; corner++) {
			// от глаза грань обходят против часовой стрелки
			float a = corner == 1 || corner == 2 ? -1 : 1, b = corner > 1 ? 1 : 0;
			to.at(corner, x + tail.x * b + side.x * a, y + tail.y * b + side.y * a, z + tail.z * b + side.z * a);
		}
	}
}
