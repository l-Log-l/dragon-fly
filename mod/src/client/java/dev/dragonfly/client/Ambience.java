package dev.dragonfly.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Огонь факелов, дым и капли на конструкциях. Игра каждый тик наугад трогает клетки вокруг игрока, и до двора её выбор не доходит.
 * Здесь каждой клетке конструкции достаётся ровно та же вероятность, что и блоку мира на таком же расстоянии.
 */
public final class Ambience {
	/** Сколько раз игра выбирает клетку в ближнем и в дальнем кубе, и половины их сторон. */
	private static final int TRIES = 667, NEAR = 16, FAR = 32;
	/** До стольких клеток быстрее перебрать все, чем гадать, как игра. */
	private static final int FEW = 3000;
	/** Настолько ниже блока висит капля. */
	private static final double HANGS = 0.05;

	private static final double[] NEARBY = weights(NEAR), AFAR = weights(FAR);

	private Ambience() {
	}

	/** Вероятность, что разность двух случайных чисел от 0 до {@code reach} равна этой. */
	private static double[] weights(int reach) {
		double[] weights = new double[FAR];
		for (int i = 0; i < reach; i++) {
			weights[i] = (double) (reach - i) / (reach * reach);
		}
		return weights;
	}

	/**
	 * Капля под блоком, на котором стоит вода. Правила те же, что у игры, только низ здесь — любая сторона двора.
	 *
	 * @param wet клетка с водой
	 */
	public static void drip(ClientLevel level, BlockPos wet, Direction down, ParticleOptions drop) {
		BlockPos pos = wet.relative(down);
		BlockState state = level.getBlockState(pos);
		if (!level.getFluidState(pos).isEmpty()) {
			return;
		}
		Direction up = down.getOpposite();
		VoxelShape shape = state.getCollisionShape(level, pos);
		double bottom = 0;
		if (reach(shape, up) < 1) {
			// воду держит дно её собственной клетки
			if (!level.getBlockState(wet).isFaceSturdy(level, wet, down)) {
				return;
			}
			shape = Shapes.block();
		} else if (state.is(BlockTags.IMPERMEABLE)) {
			return;
		} else {
			bottom = reach(shape, down);
			BlockPos under = pos.relative(down);
			if (bottom == 1 && (!level.getFluidState(under).isEmpty() || reach(level.getBlockState(under).getCollisionShape(level, under), up) == 1)) {
				return;
			}
		}
		double[] at = new double[3];
		for (Direction.Axis axis : Direction.Axis.values()) {
			at[axis.ordinal()] = pos.get(axis) + (axis != down.getAxis() ? Mth.lerp(level.random.nextDouble(), shape.min(axis), shape.max(axis))
					: 0.5 + (bottom + HANGS - 0.5) * down.getAxisDirection().getStep());
		}
		level.addParticle(drop, at[0], at[1], at[2], 0, 0, 0);
	}

	/** Докуда форма блока достаёт в эту сторону от противоположной грани клетки. */
	private static double reach(VoxelShape shape, Direction side) {
		return side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? shape.max(side.getAxis()) : 1 - shape.min(side.getAxis());
	}

	/** @param x,y,z блок, в котором игрок */
	public static void tick(ClientLevel level, int x, int y, int z, @Nullable Block marker) {
		RandomSource random = RandomSource.createNewThreadLocalInstance();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (ClientConstruct construct : ClientConstructs.of(level).all()) {
			BlockPos eye = BlockPos.containing(construct.toYard(x + 0.5, y + 0.5, z + 0.5));
			AABB box = construct.box().move(construct.zero);
			int lowX = Math.max(eye.getX() - FAR + 1, Mth.floor(box.minX)), highX = Math.min(eye.getX() + FAR, Mth.floor(box.maxX));
			int lowY = Math.max(eye.getY() - FAR + 1, Mth.floor(box.minY)), highY = Math.min(eye.getY() + FAR, Mth.floor(box.maxY));
			int lowZ = Math.max(eye.getZ() - FAR + 1, Mth.floor(box.minZ)), highZ = Math.min(eye.getZ() + FAR, Mth.floor(box.maxZ));
			if (lowX >= highX || lowY >= highY || lowZ >= highZ) {
				continue;
			}
			if ((long) (highX - lowX) * (highY - lowY) * (highZ - lowZ) > FEW) {
				for (int i = 0; i < TRIES; i++) {
					level.doAnimateTick(eye.getX(), eye.getY(), eye.getZ(), NEAR, random, marker, pos);
					level.doAnimateTick(eye.getX(), eye.getY(), eye.getZ(), FAR, random, marker, pos);
				}
				continue;
			}
			for (int atX = lowX; atX < highX; atX++) {
				int dx = Math.abs(atX - eye.getX());
				for (int atY = lowY; atY < highY; atY++) {
					int dy = Math.abs(atY - eye.getY());
					double near = TRIES * NEARBY[dx] * NEARBY[dy], far = TRIES * AFAR[dx] * AFAR[dy];
					for (int atZ = lowZ; atZ < highZ; atZ++) {
						int dz = Math.abs(atZ - eye.getZ());
						if (random.nextFloat() < near * NEARBY[dz] + far * AFAR[dz]) {
							level.doAnimateTick(atX, atY, atZ, 1, random, marker, pos);
						}
					}
				}
			}
		}
	}
}
