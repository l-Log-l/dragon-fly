package dev.dragonfly.client.isle;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.dragonfly.DragonFly;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.BlitRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix3x2f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;

/**
 * Мольберт: рисует трёхмерное в свою картинку, а экран кладёт её, как любую другую. Рисуется прямо тогда, когда экран собирают: проход самого
 * экрана начнётся позже. Свет здесь свой — солнце с тенями, небо, лампы: у меню мира нет, и спросить его не у кого.
 */
final class Easel implements AutoCloseable {
	/** Лампа: где она, как далеко достаёт и какого цвета. */
	record Lamp(Vector3f at, float reach, Vector3f ink) {
	}

	/** Что нарисовать и где поставить. */
	private record Piece(Mesh mesh, GpuBufferSlice place) {
	}

	/** Сколько ламп и кругов на воде видит шейдер. */
	static final int LAMPS = 4, RINGS = 4;
	/** Сколько точек самое большее на холсте: он крупнее, чем нужно экрану, — так сглаживаются края. */
	private static final double MOST = 3.2e6;
	/** Сколько блоков от середины накрывает тень и на сколько она размыта, блоков. */
	private static final float SHADED = 15, SOFT = 0.07F;
	private static final int UNIFORM = new Std140SizeCalculator().putMat4f().putMat4f().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4()
			.putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().get();

	private static final RenderPipeline SHADE = ink("shade", "core/isle").withShaderDefine("ISLE_SHADE").withSampler("Sampler0").build();
	private static final RenderPipeline SOLID = ink("solid", "core/isle").withSampler("Sampler0").withSampler("Shadow").build();
	private static final RenderPipeline WATER = ink("water", "core/isle_water").withSampler("Shadow").withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA).withDepthWrite(false).withCull(false).build();

	private static RenderPipeline.Builder ink(String name, String fragment) {
		return RenderPipeline.builder().withLocation(DragonFly.id("pipeline/isle_" + name)).withVertexShader(DragonFly.id("core/isle")).withFragmentShader(DragonFly.id(fragment))
				.withVertexFormat(Mesh.FORMAT, VertexFormat.Mode.QUADS).withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER).withUniform("Isle", UniformType.UNIFORM_BUFFER)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST);
	}

	private final TextureTarget shade;
	private final GpuBuffer light = RenderSystem.getDevice().createBuffer(() -> "Dragon Fly isle light", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, UNIFORM);
	private @Nullable TextureTarget sheet;
	private final List<Piece> solid = new ArrayList<>(), clear = new ArrayList<>();

	/** @param side сторона карты теней, точек */
	Easel(int side) {
		shade = new TextureTarget("Dragon Fly isle shade", side, side, true);
	}

	/** Поставить это сюда. */
	void put(@Nullable Mesh mesh, Matrix4f place) {
		put(mesh, place, 1);
	}

	/** @param bright во сколько раз ярче */
	void put(@Nullable Mesh mesh, Matrix4f place, float bright) {
		if (mesh != null) {
			solid.add(piece(mesh, place, bright));
		}
	}

	/** Вода: просвечивает и тени не бросает. */
	void pour(@Nullable Mesh mesh, Matrix4f place) {
		if (mesh != null) {
			clear.add(piece(mesh, place, 1));
		}
	}

	private static Piece piece(Mesh mesh, Matrix4f place, float bright) {
		return new Piece(mesh, RenderSystem.getDynamicUniforms().writeTransform(place, new Vector4f(bright, bright, bright, 1), new Vector3f(), new Matrix4f()));
	}

	/**
	 * Рисует всё, что поставили.
	 *
	 * @param middle вокруг чего лежит тень
	 * @param rings круги на воде: x, z, сколько им секунд, как высоки
	 */
	void draw(View view, Look look, Vector3f middle, List<Lamp> lamps, List<Vector4f> rings, float time) {
		int scale = Minecraft.getInstance().getWindow().getGuiScale();
		double wide = view.wide() * scale, high = view.high() * scale;
		int over = wide * high * 4 <= MOST ? 2 : 1;
		int width = Math.max((int) (wide * over), 1), height = Math.max((int) (high * over), 1);
		if (sheet == null) {
			sheet = new TextureTarget("Dragon Fly isle", width, height, true);
		} else if (sheet.width != width || sheet.height != height) {
			sheet.resize(width, height);
		}
		light(view, look, middle, lamps, rings, time);

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		var blocks = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
		var dots = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		try (RenderPass pass = encoder.createRenderPass(() -> "Dragon Fly isle shade", shade.getColorTextureView(), OptionalInt.empty(), shade.getDepthTextureView(), OptionalDouble.of(1))) {
			pass.setPipeline(SHADE);
			pass.setUniform("Isle", light);
			pass.bindTexture("Sampler0", blocks, dots);
			run(pass, solid);
		}
		try (RenderPass pass = encoder.createRenderPass(() -> "Dragon Fly isle", sheet.getColorTextureView(), OptionalInt.of(0), sheet.getDepthTextureView(), OptionalDouble.of(1))) {
			pass.setPipeline(SOLID);
			pass.setUniform("Isle", light);
			pass.bindTexture("Sampler0", blocks, dots);
			pass.bindTexture("Shadow", shade.getDepthTextureView(), dots);
			run(pass, solid);
			if (!clear.isEmpty()) {
				pass.setPipeline(WATER);
				pass.setUniform("Isle", light);
				pass.bindTexture("Shadow", shade.getDepthTextureView(), dots);
				run(pass, clear);
			}
		}
		solid.clear();
		clear.clear();
	}

	private static void run(RenderPass pass, List<Piece> pieces) {
		RenderSystem.AutoStorageIndexBuffer order = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
		for (Piece piece : pieces) {
			int count = 6 * piece.mesh.quads();
			pass.setUniform("DynamicTransforms", piece.place);
			pass.setVertexBuffer(0, piece.mesh.corners());
			pass.setIndexBuffer(order.getBuffer(count), order.type());
			pass.drawIndexed(0, 0, count, 1);
		}
	}

	private void light(View view, Look look, Vector3f middle, List<Lamp> lamps, List<Vector4f> rings, float time) {
		Vector3f sun = look.sun().normalize(new Vector3f());
		// 0…1 по всем трём осям: так карту и читают
		Matrix4f shaded = new Matrix4f().translation(0.5F, 0.5F, 0.5F).scale(0.5F).ortho(-SHADED, SHADED, -SHADED, SHADED, -SHADED * 2, SHADED * 2)
				.lookAt(new Vector3f(middle).add(sun), middle, new Vector3f(0, 1, 0));
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Std140Builder to = Std140Builder.onStack(stack, UNIFORM).putMat4f(view.eye()).putMat4f(shaded).putVec4(sun.x, sun.y, sun.z, time);
			ink(to, look.sunInk(), SOFT / (2 * SHADED));
			ink(to, look.skyInk(), 0);
			ink(to, look.groundInk(), 0);
			for (int i = 0; i < LAMPS; i++) {
				if (i < lamps.size()) {
					Lamp lamp = lamps.get(i);
					ink(to, lamp.at, lamp.reach);
					ink(to, lamp.ink, 0);
				} else {
					to.putVec4(0, 0, 0, 0).putVec4(0, 0, 0, 0);
				}
			}
			for (int i = 0; i < RINGS; i++) {
				Vector4fc ring = i < rings.size() ? rings.get(i) : new Vector4f();
				to.putVec4(ring);
			}
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(light.slice(), to.get());
		}
	}

	private static void ink(Std140Builder to, Vector3fc ink, float rest) {
		to.putVec4(ink.x(), ink.y(), ink.z(), rest);
	}

	/** Кладёт картинку на экран. */
	void show(GuiGraphics graphics, float x, float y, float width, float height) {
		if (sheet != null && sheet.getColorTextureView() != null) {
			graphics.guiRenderState.submitGuiElement(new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
					TextureSetup.singleTexture(sheet.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)), new Matrix3x2f(graphics.pose()).translate(x, y),
					0, 0, Math.round(width), Math.round(height), 0, 1, 1, 0, -1, graphics.scissorStack.peek()));
		}
	}

	@Override
	public void close() {
		shade.destroyBuffers();
		light.close();
		if (sheet != null) {
			sheet.destroyBuffers();
		}
	}
}
