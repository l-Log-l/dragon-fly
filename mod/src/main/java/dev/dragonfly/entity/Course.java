package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Grid;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.yard.Yard;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.navigation.WallClimberNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Как мобы живут на палубе. Путь ищется и проходится по клеткам двора, где корабль неподвижен и стоит ровно, поэтому неважно, летит он
 * или кружится. А само существо всё это время в мире: во дворе оно только на миг, пока меряет от себя до блока.
 *
 * <p>Пока моб думает, клетка под ним — клетка палубы. Поэтому и чувства, и цели игры и модов видят вокруг него его корабль.
 */
public final class Course {
	private Course() {
	}

	// где он

	/** Палуба, по клеткам которой оно ходит. {@code null} — по клеткам мира: корабля под ним нет или он лёг набок. */
	public static @Nullable Construct deck(Entity entity) {
		Construct host = Constructs.of(entity.level()).isEmpty() ? null : Ride.host(entity);
		return host != null && host.frame().upright() >= Placement.UPRIGHT ? host : null;
	}

	/** Среди чьих клеток оно стоит прямо сейчас: у кого оно в гостях. {@code null} — среди клеток мира. */
	public static @Nullable Construct here(Entity entity) {
		Visit visit = Visit.of(entity);
		return visit == null ? null : visit.construct();
	}

	/** Клетка, в которой оно стоит: на палубе — клетка двора. */
	public static BlockPos place(Entity entity) {
		Construct deck = here(entity) == null ? deck(entity) : null;
		return deck == null ? entity.blockPosition() : Figure.cell(deck, entity, 0);
	}

	// чем мерить

	/** В какой клетке палубы или мира видно эту. {@code null} — её конструкции уже нет. */
	public static @Nullable BlockPos cell(Level level, @Nullable Construct grid, BlockPos pos) {
		Construct owner = Constructs.at(level, pos);
		if (owner == null && Yard.contains(pos)) {
			return null;
		}
		if (owner == grid) {
			return pos;
		}
		Vec3 at = owner == null ? Vec3.atCenterOf(pos) : owner.toWorld(Vec3.atCenterOf(pos));
		return BlockPos.containing(grid == null ? at : grid.toYard(at));
	}

	/** Та же клетка — среди тех, где существо стоит сейчас. */
	public static BlockPos local(Entity entity, BlockPos pos) {
		BlockPos cell = cell(entity.level(), here(entity), pos);
		return cell == null ? pos : cell;
	}

	/** Та же точка — в тех же осях, в которых сейчас меряется место существа. {@code null} — её конструкции уже нет. */
	public static @Nullable Vec3 local(Entity entity, Vec3 at) {
		Construct grid = here(entity), owner = Constructs.at(entity.level(), at.x, at.z);
		if (owner == null && Yard.contains(at.x)) {
			return null;
		}
		if (grid == owner) {
			return at;
		}
		Vec3 world = owner == null ? at : owner.toWorld(at);
		return grid == null ? world : grid.toYard(world);
	}

	/** Клетка, где стоит существо, — на той сетке, по которой проложен этот путь. */
	public static BlockPos beside(Path path, Entity target) {
		BlockPos place = place(target);
		BlockPos cell = path.getNodeCount() == 0 ? null : cell(target.level(), Constructs.at(target.level(), path.getNodePos(0)), place);
		return cell == null ? place : cell;
	}

	// среди блоков палубы

	/** Делает что-то, пока существо стоит среди блоков своей палубы: там оно меряет от себя до них. На земле всё как обычно. */
	public static <T> T among(Entity entity, Supplier<T> action) {
		return among(entity, deck(entity), action);
	}

	/** То же среди блоков той конструкции, чья это клетка. */
	public static <T> T among(Entity entity, BlockPos pos, Supplier<T> action) {
		return among(entity, Constructs.at(entity.level(), pos), action);
	}

	public static <T> T among(Entity entity, @Nullable Construct grid, Supplier<T> action) {
		try (Visit visit = Visit.stand(entity, grid)) {
			return action.get();
		}
	}

	/** То же, если дело — в какой-то точке: ему она достанется в тех же осях, что и само существо. */
	public static <T> @Nullable T among(Entity entity, Vec3 at, Function<Vec3, @Nullable T> action) {
		try (Visit visit = Visit.stand(entity, deck(entity))) {
			Vec3 local = local(entity, at);
			return local == null ? null : action.apply(local);
		}
	}

	/** То же, если дано направление в осях мира. */
	public static <T> T along(Entity entity, double x, double z, Function<Vec3, T> action) {
		try (Visit visit = Visit.stand(entity, deck(entity))) {
			Vec3 way = new Vec3(x, 0, z);
			return action.apply(visit == null ? way : visit.construct().frame().turnIn(way));
		}
	}

	/** Мозг, цели и чувства моба. */
	public static void think(Mob mob, Runnable thoughts) {
		Construct deck = deck(mob);
		if (deck == null) {
			thoughts.run();
		} else {
			as(mob, Figure.cell(deck, mob, 0), thoughts);
		}
	}

	/** На это время существо для игры — в этой клетке. А если за это время его переставили, то уже там, куда поставили. */
	private static void as(Entity entity, BlockPos cell, Runnable action) {
		BlockPos before = entity.blockPosition;
		BlockState inside = entity.inBlockState;
		entity.blockPosition = cell;
		entity.inBlockState = null;
		try {
			action.run();
		} finally {
			if (entity.blockPosition == cell) {
				entity.blockPosition = before;
				entity.inBlockState = inside;
			}
		}
	}

	// путь

	/**
	 * Ищет путь к этим местам, где бы они ни были: на палубе, на земле или на чужом корабле.
	 *
	 * @param search ищет по той сетке, на которой моб сейчас стоит
	 */
	public static @Nullable Path find(Mob mob, Set<BlockPos> targets, Function<Set<BlockPos>, @Nullable Path> search) {
		Construct grid = here(mob);
		if (grid == null && targets.stream().noneMatch(Yard::contains)) {
			return search.apply(targets);
		}
		// два места могут попасть в одну клетку, а одинаковых целей поиск не терпит
		Map<BlockPos, BlockPos> cells = new LinkedHashMap<>();
		for (BlockPos target : targets) {
			BlockPos cell = cell(mob.level(), grid, target);
			if (cell != null) {
				cells.putIfAbsent(cell, target);
			}
		}
		Path path = cells.isEmpty() ? null : search.apply(cells.keySet());
		if (path != null) {
			// по цели пути игра узнаёт, к какой кровати он ведёт
			path.target = cells.getOrDefault(path.target, path.target);
		}
		return path;
	}

	/** Шаг по пути — среди тех же клеток, по которым он проложен. */
	public static void follow(Mob mob, PathNavigation navigation, Runnable step) {
		Construct deck = deck(mob);
		BlockPos next = next(navigation);
		if (next == null || deck == null && !Yard.contains(next)) {
			step.run();
			return;
		}
		Level level = mob.level();
		if (navigation.isInProgress() && Constructs.at(level, next) != deck) {
			// он сошёл на берег или поднялся на борт: дальше — по другим клеткам. Не вышло сразу — пока идёт по прежним
			navigation.recomputePath();
			next = next(navigation);
		}
		Construct grid = next == null ? null : Constructs.at(level, next);
		if (next != null && grid == null && Yard.contains(next)) {
			// корабля, по которому он шёл, больше нет
			navigation.stop();
			if (navigation instanceof WallClimberNavigation climber) {
				climber.pathToPosition = null;
			}
			grid = deck;
		}
		if (grid == null) {
			as(mob, BlockPos.containing(mob.position()), step);
			return;
		}
		try (Visit visit = Visit.stand(mob, grid)) {
			step.run();
		}
	}

	/** Куда он сейчас шагает. Лазящий по стенам, пройдя путь, ещё тянется к самой цели. */
	private static @Nullable BlockPos next(PathNavigation navigation) {
		Path path = navigation.getPath();
		if (path != null && !path.isDone()) {
			return path.getNextNodePos();
		}
		return navigation instanceof WallClimberNavigation climber ? climber.pathToPosition : null;
	}

	/** Дверь, которую видно в этой клетке, — где она стоит на самом деле: калитка причала для идущего с палубы, люк корабля для идущего с берега. */
	public static @Nullable BlockPos door(Level level, BlockPos pos) {
		if (!Yard.contains(pos) && Constructs.of(level).over(pos.getX(), pos.getZ()).isEmpty()) {
			return null;
		}
		BlockPos door = Grid.around(level, pos).source(pos.getX(), pos.getY(), pos.getZ());
		return level.getBlockState(door).getBlock() instanceof DoorBlock ? door : null;
	}
}
