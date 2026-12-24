package dev.dragonfly.client.sound;

import dev.dragonfly.block.Materials;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/**
 * Чем окружён игрок. Лучи во все стороны находят стены, склоны и пустоту между ними, а отсюда известно всё остальное: когда
 * и насколько громким вернётся эхо от каждого места, долго ли гудит пещера и почему в поле тихо (формула Эйринга).
 */
final class Surroundings {
	private static final int RAYS = 48;
	private static final double REACH = 128;
	/** Сколько тиков и на сколько блоков вокруг это остаётся правдой. */
	private static final int LASTS = 30;
	private static final double NEAR = 3;
	/** Больше стольких блоков стены уже ничего не меняют. */
	private static final double THICK = 6;
	/** Эхо, опоздавшее на столько секунд, слышно само по себе и со своей стороны. */
	private static final double APART = 0.09;
	/** Склон — это всё, что в пределах этого косинуса от самого громкого места и не дальше стольких секунд от него. Склонов не больше трёх. */
	private static final double ASIDE = 0.6, TOGETHER = 0.12;
	private static final int SIDES = 3;
	/** Эхо тише этой доли самого звука за ним не расслышать. */
	private static final double FAINT = 0.05;

	/** @param returns какую долю звука он отражает */
	private record Wall(Vec3 at, Vec3 side, double far, double returns) {
	}

	/** Отражение от одного места: опаздывает на столько секунд и тише самого звука во столько раз. */
	private record Return(Wall wall, double later, double gain) {
	}

	/** Дальний склон: в какой он стороне, сколько до него блоков, и все отражения от него по порядку. */
	record Slope(Vec3 way, double far, double[] later, double[] gains) {
	}

	/** Что ответит место: общий отзвук и дальние склоны. */
	record Answers(Room.Echo echo, List<Slope> slopes) {
	}

	private final Vec3 ear;
	private final int when;
	private final List<Wall> walls = new ArrayList<>();
	/** Какая доля сторон открыта. */
	private final double open;
	private final double size, fades, soaks;

	Surroundings(ClientLevel level, Vec3 ear, int now) {
		this.ear = ear;
		when = now;
		int missed = 0;
		double far = 0, returns = 0;
		// из-под воды её поверхность не стена
		ClipContext.Fluid fluid = dives() ? ClipContext.Fluid.NONE : ClipContext.Fluid.ANY;
		for (int i = 0; i < RAYS; i++) {
			// витки спирали кладут лучи на сферу ровно
			double y = 1 - 2 * (i + 0.5) / RAYS, flat = Math.sqrt(1 - y * y), turn = i * 2.399963;
			Vec3 to = ear.add(REACH * flat * Math.cos(turn), REACH * y, REACH * flat * Math.sin(turn));
			BlockHitResult hit = level.clip(new ClipContext(ear, to, ClipContext.Block.COLLIDER, fluid, CollisionContext.empty()));
			if (hit.getType() == HitResult.Type.MISS) {
				missed++;
				continue;
			}
			Wall wall = new Wall(hit.getLocation(), hit.getDirection().getUnitVec3(), hit.getLocation().distanceTo(ear), returns(level.getBlockState(hit.getBlockPos())));
			walls.add(wall);
			far += wall.far;
			returns += wall.returns;
		}
		open = missed / (double) RAYS;
		int count = Math.max(walls.size(), 1);
		size = Math.max(far / count, 1);
		soaks = Mth.clamp(open + (1 - open) * (1 - returns / count), 0.03, 0.99);
		fades = Mth.clamp(0.0537 * size / -Math.log(1 - soaks), 0.12, 3.5);
	}

	private static boolean dives() {
		return Minecraft.getInstance().gameRenderer.getMainCamera().getFluidInCamera() == FogType.WATER;
	}

	private static double returns(BlockState state) {
		if (state.liquid()) {
			return 0.95;
		}
		return switch (Materials.debris(state)) {
			case STONE, METAL, GLASS, ICE -> 0.95;
			case WOOD -> 0.85;
			case GRAVEL, SOIL, SAND -> 0.55;
			case JELLY -> 0.5;
			case LEAVES, CLOTH, SNOW -> 0.35;
			case NOTHING -> 0.7;
		};
	}

	boolean fits(Vec3 ear, int now) {
		return now - when < LASTS && ear.closerThan(this.ear, NEAR);
	}

	/** Чем отзовётся место на звук отсюда. {@code slopes} — дальние склоны ответят отдельно, каждый со своей стороны. */
	Answers answers(Vec3 at, boolean slopes) {
		double far = Mth.clamp(at.distanceTo(ear), 2, 60), all = 0;
		List<Return> returns = new ArrayList<>();
		for (Wall wall : walls) {
			Vec3 way = at.subtract(wall.at);
			double path = Math.max(way.length(), 1.5), faces = way.dot(wall.side) / path;
			if (faces > 0) {
				// рассеивает стена во все стороны, и каждый луч стоит за свою долю сферы
				double gain = Math.min(far / path * Math.sqrt(4 * wall.returns * faces / RAYS), 0.35);
				if (gain > 0.004) {
					returns.add(new Return(wall, Math.max(path + wall.far - far, 0) / Tape.SOUND, gain));
					all += gain * gain;
				}
			}
		}
		double less = Math.min(1, 1 / Math.sqrt(Math.max(all, 1e-9)));
		List<Slope> found = slopes ? slopes(returns, less) : List.of();
		// источник дальше стен — это уже в другом месте, а под открытым небом гудеть нечему
		double inside = Math.min(far / size, 2), closed = Math.max(1 - open / 0.45, 0);
		double late = Math.min(4 * inside * inside * (1 - soaks) * (1 - soaks) / soaks * closed * closed, 0.45);
		return new Answers(new Room.Echo(returns.stream().mapToDouble(Return::later).toArray(), returns.stream().mapToDouble(one -> one.gain * less).toArray(),
				1.33 * size, fades, Math.sqrt(late)), found);
	}

	/** Забирает из отражений самые громкие из дальних, вместе с соседними. */
	private List<Slope> slopes(List<Return> returns, double less) {
		List<Slope> found = new ArrayList<>();
		List<Return> late = new ArrayList<>(returns.stream().filter(one -> one.later > APART).sorted(Comparator.comparingDouble(Return::gain).reversed()).toList());
		while (found.size() < SIDES && !late.isEmpty()) {
			Return loudest = late.getFirst();
			Vec3 side = loudest.wall.at.subtract(ear).normalize();
			List<Return> own = late.stream().filter(one -> Math.abs(one.later - loudest.later) < TOGETHER && one.wall.at.subtract(ear).dot(side) > ASIDE * one.wall.far)
					.sorted(Comparator.comparingDouble(Return::later)).toList();
			late.removeAll(own);
			if (less * Math.sqrt(own.stream().mapToDouble(one -> one.gain * one.gain).sum()) > FAINT) {
				returns.removeAll(own);
				found.add(new Slope(side, loudest.wall.far, own.stream().mapToDouble(Return::later).toArray(), own.stream().mapToDouble(one -> one.gain * less).toArray()));
			}
		}
		return found;
	}

	/** Сколько блоков стены между игроком и этим местом. Звук огибает углы, поэтому ищет самый свободный из трёх путей. */
	static double through(ClientLevel level, Vec3 ear, Vec3 at) {
		double least = THICK;
		for (int i = 0; i < 3 && least > 0; i++) {
			least = Math.min(least, between(level, ear, at.add(0, 0.8 + 1.7 * i, 0), least));
		}
		BlockHitResult hull = level.clip(new ClipContext(ear, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
		if (hull.getType() != HitResult.Type.MISS && Yard.contains(hull.getBlockPos().getX()) && !hull.getLocation().closerThan(at, 3)) {
			least = Math.min(least + 1, THICK);
		}
		boolean dives = dives();
		if (dives || level.getFluidState(BlockPos.containing(at)).is(FluidTags.WATER)) {
			least = Math.min(least + (dives ? 2.5 : 1), THICK);
		}
		return least;
	}

	private static double between(ClientLevel level, Vec3 ear, Vec3 at, double most) {
		Vec3 way = at.subtract(ear);
		double far = way.length(), found = 0;
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
		for (double along = 0.5; along < far - 1.5 && found < most; along += 0.5) {
			Vec3 now = ear.add(way.scale(along / far));
			found += level.getBlockState(cell.set(now.x, now.y, now.z)).isSolidRender() ? 0.5 : 0;
		}
		return found;
	}
}
