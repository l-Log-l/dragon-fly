package dev.dragonfly.create;

import com.zurrtum.create.client.flywheel.api.backend.RenderContext;
import com.zurrtum.create.client.flywheel.api.instance.InstancerProvider;
import com.zurrtum.create.client.flywheel.api.visualization.VisualEmbedding;
import com.zurrtum.create.client.flywheel.api.visualization.VisualizationContext;
import dev.dragonfly.api.Construct;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Position;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Механизмы одной конструкции. Flywheel раскладывает их от угла одного из её блоков, а где этот угол в мире, узнаёт каждый кадр: сдвинуть
 * надо одну матрицу, а не каждую шестерню.
 */
public final class Deck implements VisualizationContext {
	/** Свет на борту пересматривают не чаще, чем раз в столько наносекунд, пока она движется, и раз в столько, когда стоит: на ней могли зажечь лампу. */
	private static final long MOVING = 100_000_000, STANDING = 500_000_000;
	/** Сдвиг в блоках и поворот в радианах, после которых свет вокруг уже другой. */
	private static final float STIR = 0.05F;

	private final Level level;
	/** Рядом с самими механизмами: их места хранятся во {@code float}, и от начала мира до двора шаг у него — два блока. */
	private final BlockPos anchor;
	private final VisualEmbedding embedding;
	private final LongSet sections = new LongOpenHashSet();
	private Matrix4f place = new Matrix4f(), lit = place;
	/** Откуда {@link #place} отсчитано. */
	private Vec3i origin = Vec3i.ZERO;
	private long relit;
	private int machines;

	Deck(VisualizationContext world, BlockEntity first) {
		level = first.getLevel();
		anchor = first.getBlockPos().immutable();
		embedding = world.createEmbedding(anchor);
	}

	void enter(BlockEntity machine) {
		machines++;
		sections.add(SectionPos.asLong(machine.getBlockPos()));
	}

	/** @return ушёл ли последний */
	boolean leave() {
		return --machines == 0;
	}

	void close() {
		embedding.delete();
	}

	/**
	 * Ставит её туда, где она в этом кадре. Конструкции уже нет, а её механизмы ещё не убраны — они остаются на прежнем месте.
	 *
	 * @param origin от какого угла блока Flywheel считает весь мир
	 */
	void place(Vec3i origin) {
		Construct ship = Construct.at(level, anchor);
		if (ship != null) {
			place = ship.matrix(anchor, Vec3.atLowerCornerOf(origin));
			this.origin = origin;
			embedding.transforms(place, new Matrix3f(place));
		}
	}

	/** Секции, где механизмам пора пересмотреть свой свет: он хранится при них и сам за кораблём не идёт. */
	LongSet dim(long now) {
		if (now - relit < (place.equals(lit, STIR) ? STANDING : MOVING)) {
			return LongSet.of();
		}
		relit = now;
		lit = place;
		return sections;
	}

	/** Кадр, в котором нарисованное от {@link #anchor} встаёт на место без вложения. */
	public RenderContext aboard(RenderContext world, Vec3i origin) {
		Vec3 eye = world.camera().position();
		float x = (float) (eye.x - origin.getX()), y = (float) (eye.y - origin.getY()), z = (float) (eye.z - origin.getZ());
		return new Aboard(world, new Matrix4f(world.viewProjection()).translate(-x, -y, -z).mul(place).translate(x, y, z));
	}

	/** Где в мире Flywheel это место среди механизмов. */
	public Vector3f world(float x, float y, float z) {
		return place.transformPosition(x, y, z, new Vector3f());
	}

	/** Квадрат расстояния от глаза до этого блока, где бы он сейчас ни летел. */
	public double apart(BlockPos pos, Position eye) {
		Vector3f at = world(pos.getX() - anchor.getX() + 0.5F, pos.getY() - anchor.getY() + 0.5F, pos.getZ() - anchor.getZ() + 0.5F);
		return Mth.lengthSquared(at.x + origin.getX() - eye.x(), at.y + origin.getY() - eye.y(), at.z + origin.getZ() - eye.z());
	}

	@Override
	public InstancerProvider instancerProvider() {
		return embedding.instancerProvider();
	}

	@Override
	public Vec3i renderOrigin() {
		return anchor;
	}

	@Override
	public VisualEmbedding createEmbedding(Vec3i origin) {
		return embedding.createEmbedding(origin);
	}
}
