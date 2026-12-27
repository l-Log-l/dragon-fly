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
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.construct.Patch;
import java.util.List;
import java.util.function.UnaryOperator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Медовая плёнка вокруг склеенных областей. Рисуется дважды: спереди — вся, а сквозь то, что её загораживает, — одни бледные кромки,
 * иначе не понять, где область кончается за кораблём.
 */
public final class GlueFilm {
	/**
	 * Плёнка на одной области.
	 *
	 * @param place    где она сейчас видна: переводит точку мира или двора в точку мира
	 * @param strength насколько она яркая; обычная — 1, больше {@link #STRONGEST} не бывает
	 * @param golden   цвета мёда она или серая
	 * @param runs     бегут ли по кромке штрихи
	 */
	public record Coat(Patch patch, UnaryOperator<Vec3> place, int color, float strength, boolean golden, boolean runs) {
	}

	/** Во столько раз сила больше прозрачности вершины: у той предел — единица. */
	private static final float STRONGEST = 4;
	/** На столько плёнка отстоит от блоков, чтобы не мерцать с их гранями. */
	private static final double GAP = 1 / 64.0;
	private static final Identifier HONEY = Identifier.withDefaultNamespace("block/honey_block_side");

	private static final RenderPipeline SEEN = pipeline("glue").withSampler("Sampler0").withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST).build();
	private static final RenderPipeline BEHIND = pipeline("glue_behind").withShaderDefine("DRAGONFLY_BEHIND").withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST).build();
	private static final RenderPipeline BEHIND_HAND = Overlay.pastHand(pipeline("glue_behind_hand").withShaderDefine("DRAGONFLY_BEHIND").withDepthTestFunction(DepthTestFunction.GREATER_DEPTH_TEST)).build();
	// картинка — настоящий мёд из атласа блоков, каким его нарисовал ресурс-пак; где он там лежит, говорит матрица картинки
	private static final RenderType FILM = RenderType.create("dragonfly_glue", RenderSetup.builder(SEEN).withTexture("Sampler0", TextureAtlas.LOCATION_BLOCKS, () -> RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true))
			.setTextureTransform(new TextureTransform("dragonfly_honey", () -> sprite(HONEY))).createRenderSetup());
	/** Сначала то, что позади. Отдельно — на случай, когда рука уже нарисована. */
	private static final List<RenderType> PASSES = List.of(RenderType.create("dragonfly_glue_behind", RenderSetup.builder(BEHIND).createRenderSetup()), FILM),
			PACK_PASSES = List.of(RenderType.create("dragonfly_glue_behind_hand", RenderSetup.builder(BEHIND_HAND).withTexture("DepthSampler", SceneDepth.ID).createRenderSetup()), FILM);

	private GlueFilm() {
	}

	private static RenderPipeline.Builder pipeline(String name) {
		RenderPipeline.Builder pipeline = RenderPipeline.builder().withLocation(DragonFly.id("pipeline/" + name)).withVertexShader(DragonFly.id("core/glue"))
				.withFragmentShader(DragonFly.id("core/glue")).withShaderDefine("DRAGONFLY_STRONGEST", STRONGEST).withVertexFormat(DefaultVertexFormat.BLOCK, VertexFormat.Mode.QUADS)
				.withBlend(BlendFunction.TRANSLUCENT).withCull(false).withDepthWrite(false).withDepthBias(-1, -1);
		for (String uniform : new String[] {"DynamicTransforms", "Projection", "Fog", "Globals"}) {
			pipeline.withUniform(uniform, UniformType.UNIFORM_BUFFER);
		}
		return pipeline;
	}

	/** Где в атласе блоков лежит картинка: сдвиг и размер. */
	static Matrix4f sprite(Identifier name) {
		TextureAtlasSprite sprite = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(name);
		return new Matrix4f().translation(sprite.getU0(), sprite.getV0(), 0).scale(sprite.getU1() - sprite.getU0(), sprite.getV1() - sprite.getV0(), 1);
	}

	/** Собирает шейдер заранее: иначе игра запнулась бы, когда игрок возьмёт клей в руку. */
	public static void prepare() {
		RenderSystem.getDevice().precompilePipeline(SEEN);
		RenderSystem.getDevice().precompilePipeline(BEHIND);
		if (ShaderPack.possible()) {
			RenderSystem.getDevice().precompilePipeline(BEHIND_HAND);
		}
	}

	/** @param camera глаз: вершины считаются от него, а поворот к нему уже стоит в матрице вида */
	public static void draw(List<Coat> coats, Vec3 camera) {
		if (coats.isEmpty()) {
			return;
		}
		List<RenderType> passes = ShaderPack.on() ? PACK_PASSES : PASSES;
		Overlay.draw(() -> {
			for (RenderType pass : passes) {
				BufferBuilder to = Tesselator.getInstance().begin(pass.mode(), pass.format());
				for (Coat coat : coats) {
					pour(coat, camera, to);
				}
				pass.draw(to.buildOrThrow());
			}
		});
	}

	private static void pour(Coat coat, Vec3 camera, BufferBuilder to) {
		AABB box = coat.patch.box().inflate(GAP);
		BlockPos size = coat.patch.size();
		int color = (int) (255 * Math.min(coat.strength / STRONGEST, 1)) << 24 | coat.color;
		for (Direction side : Direction.values()) {
			// по грани — вправо и вверх, как в dragonfly_face
			Direction.Axis axis = side.getAxis(), across = axis == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X, up = axis == Direction.Axis.Y ? Direction.Axis.Z : Direction.Axis.Y;
			int width = size.get(across), height = size.get(up);
			for (int corner = 0; corner < 4; corner++) {
				boolean right = corner == 1 || corner == 2, high = corner > 1;
				Vec3 at = new Vec3(box.minX, box.minY, box.minZ).with(axis, side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? box.max(axis) : box.min(axis))
						.with(across, right ? box.max(across) : box.min(across)).with(up, high ? box.max(up) : box.min(up));
				Vec3 place = coat.place.apply(at).subtract(camera);
				to.addVertex((float) place.x, (float) place.y, (float) place.z).setColor(color).setUv(right ? width : 0, high ? height : 0).setUv2(width, height)
						.setNormal(coat.golden ? 1 : 0, coat.runs ? 1 : 0, 0);
			}
		}
	}
}
