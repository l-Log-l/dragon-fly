package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dragonfly.construct.Sky;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Дождь и снег над кораблями. Игра рисует их столбцами шириной в блок, от карты высот и вверх, а о блоках корабля эта карта не знает.
 * Поэтому столбец, где есть корабль, разрезан на полосы, и каждая кончается там, где её вертикаль встретит палубу: сколько бы корабль ни
 * качался, в каюте сухо.
 */
public final class Rain {
	/** На сколько полос разрезан столбец: струя у тонкой стены видна внутри не дальше половины полосы. */
	private static final int STRIPS = 4;
	/** Дальше этого по высоте брызг не бывает, блоков: так у самой игры. */
	private static final int SPLASH = 10;

	/**
	 * Полосы одного столбца.
	 *
	 * @param bottoms на какой высоте мира кончается каждая
	 * @param open    на какой высоте над ними уже точно небо
	 */
	public record Strips(double[] bottoms, double open) {
	}

	/** @param like каким был бы столбец без корабля: узор струй от корабля не зависит */
	public record Column(WeatherEffectRenderer.ColumnInstance like, double[] bottoms) {
	}

	/** Столбцы над кораблями, приписаны к столбцам самой игры. */
	public interface State {
		List<Column> dragonfly$rain();

		List<Column> dragonfly$snow();
	}

	/** Куда попала капля. */
	public interface Splash {
		void at(ParticleOptions what, Vec3 place);
	}

	private Rain() {
	}

	/**
	 * Режет столбец мира на полосы. {@code null} — кораблей над ним нет.
	 *
	 * @param wayX,wayZ вдоль чего стоит его плоскость
	 * @param low       ниже этой высоты дождя уже не видно
	 */
	public static @Nullable Strips cut(Level level, int x, int z, float wayX, float wayZ, int low) {
		if (Float.isNaN(wayX) || !Sky.ships(level, x, z)) {
			return null;
		}
		int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
		double[] bottoms = new double[STRIPS];
		double open = Double.NEGATIVE_INFINITY;
		for (int i = 0; i < STRIPS; i++) {
			double aside = (i + 0.5) / STRIPS - 0.5;
			Sky.Roof roof = Sky.roof(level, x + 0.5 + wayX * aside, z + 0.5 + wayZ * aside, ground);
			bottoms[i] = Math.max(roof == null ? ground : roof.touch(), low);
			open = Math.max(open, roof == null ? ground : roof.height());
		}
		return new Strips(bottoms, open);
	}

	/**
	 * Рисует столбец так же, как игра рисует свои.
	 *
	 * @param x,z где его середина от глаза
	 */
	public static void draw(VertexConsumer builder, Column column, float x, float z, float wayX, float wayZ, double eye, int color) {
		WeatherEffectRenderer.ColumnInstance like = column.like;
		double[] bottoms = column.bottoms;
		float top = (float) (like.topY() - eye), topV = like.vOffset() + like.bottomY() * 0.25F;
		int light = like.lightCoords();
		for (int from = 0, to; from < STRIPS; from = to) {
			for (to = from + 1; to < STRIPS && bottoms[to] == bottoms[from]; to++) {
			}
			float bottom = (float) (bottoms[from] - eye);
			if (bottom >= top) {
				continue;
			}
			float left = (float) from / STRIPS, right = (float) to / STRIPS, bottomV = topV + (top - bottom) * 0.25F;
			float x0 = x + wayX * (left - 0.5F), z0 = z + wayZ * (left - 0.5F), x1 = x + wayX * (right - 0.5F), z1 = z + wayZ * (right - 0.5F);
			float u0 = like.uOffset() + left, u1 = like.uOffset() + right;
			builder.addVertex(x0, top, z0).setUv(u0, topV).setColor(color).setLight(light);
			builder.addVertex(x1, top, z1).setUv(u1, topV).setColor(color).setLight(light);
			builder.addVertex(x1, bottom, z1).setUv(u1, bottomV).setColor(color).setLight(light);
			builder.addVertex(x0, bottom, z0).setUv(u0, bottomV).setColor(color).setLight(light);
		}
	}

	/** Капля упала в этом месте мира: на палубу, мимо неё на землю или так далеко внизу, что её и не видно. */
	public static void splash(ClientLevel level, double x, double z, double eye, Splash splash) {
		int blockX = Mth.floor(x), blockZ = Mth.floor(z), ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ);
		Sky.Roof roof = Sky.roof(level, x, z, ground);
		if (roof != null) {
			splash.at(kind(roof.state()), roof.ship().toYard(x, roof.touch(), z));
		} else if (Math.abs(ground - eye) <= SPLASH) {
			BlockPos pos = new BlockPos(blockX, ground - 1, blockZ);
			BlockState state = level.getBlockState(pos);
			double top = Math.max(state.getCollisionShape(level, pos).max(Direction.Axis.Y, x - blockX, z - blockZ), state.getFluidState().getHeight(level, pos));
			splash.at(kind(state), new Vec3(x, pos.getY() + top, z));
		}
	}

	private static ParticleOptions kind(BlockState state) {
		FluidState fluid = state.getFluidState();
		return fluid.is(FluidTags.LAVA) || state.is(Blocks.MAGMA_BLOCK) || CampfireBlock.isLitCampfire(state) ? ParticleTypes.SMOKE : ParticleTypes.RAIN;
	}
}
