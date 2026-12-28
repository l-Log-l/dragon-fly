package dev.dragonfly.client.isle;

import com.mojang.blaze3d.vertex.BufferBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/** Собирает сетки из коробок с блоками: модели — самой игры, вместе с ресурспаками, а затенённые углы — свои, мира-то здесь нет. */
final class Shaper {
	/** Что это: блок, растение, без картинки. */
	private static final int BLOCK = 0, PLANT = 1;
	static final int PLAIN = 2;
	/** У воды: гладь и водопад. */
	private static final int CALM = 0, FALL = 1;
	/** Сколько света видит угол, у которого столько соседей из четырёх заслонено. */
	private static final float[] CORNERS = {1, 0.8F, 0.62F, 0.5F, 0.42F};
	/** Высота воды в блоке и на сколько слоёв водопад уходит ниже края, если лечь ему не на что. */
	private static final float LEVEL = 14 / 16F;
	private static final int DROP = 11;

	private Shaper() {
	}

	static @Nullable Mesh solid(String name, Grid grid) {
		return Mesh.of(name, to -> {
			Minecraft client = Minecraft.getInstance();
			RandomSource random = RandomSource.create();
			BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
			List<BlockModelPart> parts = new ArrayList<>();
			for (int y = 0; y < grid.high; y++) {
				for (int z = 0; z < grid.deep; z++) {
					for (int x = 0; x < grid.wide; x++) {
						BlockState state = grid.get(x, y, z);
						if (state.getRenderShape() != RenderShape.MODEL) {
							continue;
						}
						random.setSeed(state.getSeed(at.set(x, y, z)));
						parts.clear();
						client.getBlockRenderer().getBlockModel(state).collectParts(random, parts);
						for (BlockModelPart part : parts) {
							for (Direction side : Direction.values()) {
								if (Block.shouldRenderFace(state, grid.get(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ()), side)) {
									part.getQuads(side).forEach(quad -> quad(to, grid, state, at, quad));
								}
							}
							part.getQuads(null).forEach(quad -> quad(to, grid, state, at, quad));
						}
					}
				}
			}
		});
	}

	private static void quad(BufferBuilder to, Grid grid, BlockState state, BlockPos at, BakedQuad quad) {
		int tint = 0xFFFFFF;
		if (quad.isTinted()) {
			// биома здесь нет: цвет обычный, а чтобы луг не был одноцветным, у каждой клетки он чуть свой
			float own = 0.93F + 0.14F * Mth.frac(Mth.sin(at.getX() * 12.9898F + at.getZ() * 78.233F) * 43758.547F);
			tint = ARGB.scaleRGB(Minecraft.getInstance().getBlockColors().getColor(state, null, null, quad.tintIndex()), own);
		}
		// гнёт ветер листву и травинки, а тростник в три блока — нет: он разошёлся бы по швам
		boolean plant = !quad.shade(), leaves = state.getBlock() instanceof LeavesBlock, grass = state.getBlock() instanceof VegetationBlock;
		int glow = Math.max(quad.lightEmission(), state.getLightEmission());
		Vector3f side = quad.position(1).sub(quad.position(0), new Vector3f()).cross(quad.position(2).sub(quad.position(0), new Vector3f())).normalize();
		for (int i = 0; i < 4; i++) {
			Vector3fc corner = quad.position(i);
			float x = at.getX() + corner.x(), y = at.getY() + corner.y(), z = at.getZ() + corner.z();
			int sway = leaves ? 5 : grass ? Math.round(15 * Mth.clamp(corner.y(), 0, 1)) : 0;
			float light = plant ? 1 : CORNERS[hidden(grid, x, y, z, quad.direction())];
			long uv = quad.packedUV(i);
			to.addVertex(x, y, z).setColor(ARGB.color(light, tint)).setUv(UVPair.unpackU(uv), UVPair.unpackV(uv)).setUv1((plant ? PLANT : BLOCK) | glow << 4 | sway << 8, 0)
					.setNormal(side.x, side.y, side.z);
		}
	}

	/** Сколько клеток из четырёх перед этим углом грани занято. */
	private static int hidden(Grid grid, float x, float y, float z, Direction side) {
		int found = 0;
		Direction.Axis axis = side.getAxis();
		x += side.getStepX() * 0.5F;
		y += side.getStepY() * 0.5F;
		z += side.getStepZ() * 0.5F;
		for (int i = 0; i < 4; i++) {
			float a = (i & 1) == 0 ? -0.49F : 0.49F, b = (i & 2) == 0 ? -0.49F : 0.49F;
			int cellX = Mth.floor(axis == Direction.Axis.X ? x : x + a), cellY = Mth.floor(axis == Direction.Axis.Y ? y : axis == Direction.Axis.X ? y + a : y + b),
					cellZ = Mth.floor(axis == Direction.Axis.Z ? z : z + b);
			if (grid.get(cellX, cellY, cellZ).isSolidRender()) {
				found++;
			}
		}
		return found;
	}

	private static boolean wet(Grid grid, int x, int y, int z) {
		return !grid.get(x, y, z).getFluidState().isEmpty();
	}

	/** Насколько здесь глубоко: 0 — у берега, 1 — в три блока и глубже. */
	private static float depth(Grid grid, int x, int y, int z) {
		int deep = 0;
		while (deep < 3 && wet(grid, x, y - deep, z)) {
			deep++;
		}
		return deep / 3F;
	}

	/** Вода: гладь — с берегами вокруг каждой клетки, а где берега нет — водопад. */
	static @Nullable Mesh water(Grid grid) {
		return Mesh.of("water", to -> {
			for (int y = 0; y < grid.high; y++) {
				for (int z = 0; z < grid.deep; z++) {
					for (int x = 0; x < grid.wide; x++) {
						if (!wet(grid, x, y, z) || wet(grid, x, y + 1, z)) {
							continue;
						}
						float top = y + LEVEL;
						int near = 0;
						for (int i = 0; i < 8; i++) {
							BlockState bank = grid.get(x + SIDES[i][0], y, z + SIDES[i][1]);
							if (i < 4 ? !passes(bank) && bank.getFluidState().isEmpty() : bank.isSolidRender()) {
								near |= 1 << i;
							}
						}
						for (int i = 0; i < 4; i++) {
							int right = i >> 1, down = i == 1 || i == 2 ? 1 : 0;
							// глубина в углу — средняя по клеткам вокруг него, тогда дно темнеет плавно
							float deep = 0;
							for (int j = 0; j < 4; j++) {
								deep += depth(grid, x + right - (j & 1), y, z + down - (j >> 1)) / 4;
							}
							to.addVertex(x + right, top, z + down).setColor(ARGB.color(deep, 0)).setUv(right, down).setUv1(CALM, near).setNormal(0, 1, 0);
						}
						for (Direction side : Direction.Plane.HORIZONTAL) {
							int low = y;
							while (low >= 0 && passes(grid.get(x + side.getStepX(), low, z + side.getStepZ()))) {
								low--;
							}
							if (low < y) {
								fall(to, x, z, top, low < 0 ? y - DROP : low + 1, low >= 0, side);
							}
						}
					}
				}
			}
		});
	}

	/** Берег по сторонам и по углам — в том порядке, в каком его ждёт шейдер. */
	private static final int[][] SIDES = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}, {-1, -1}, {1, -1}, {-1, 1}, {1, 1}};

	/** Не задержит ли этот блок воду, которая льётся через край. */
	private static boolean passes(BlockState state) {
		return state.getFluidState().isEmpty() && !state.blocksMotion();
	}

	/** @param lands ложится ли на что-то внизу; иначе под конец рвётся на капли */
	private static void fall(BufferBuilder to, int x, int z, float top, float bottom, boolean lands, Direction side) {
		float off = 0.02F;
		int end = Math.round(255 * Math.max(bottom, 0) / 32);
		boolean along = side.getAxis() == Direction.Axis.Z;
		float middleX = x + 0.5F + side.getStepX() * (0.5F + off), middleZ = z + 0.5F + side.getStepZ() * (0.5F + off);
		for (int i = 0; i < 4; i++) {
			float right = i >> 1, down = i == 1 || i == 2 ? 1 : 0, aside = right - 0.5F;
			to.addVertex(along ? middleX + aside : middleX, down == 0 ? top : bottom, along ? middleZ : middleZ + aside).setColor(end, lands ? 255 : 0, 0, 255).setUv(right, down * (top - bottom)).setUv1(FALL, 0)
					.setNormal(side.getStepX(), 0, side.getStepZ());
		}
	}
}
