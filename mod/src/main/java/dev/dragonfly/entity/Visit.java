package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Визит во двор. Блоки конструкции стоят не там, где их видно, а игра и моды меряют от существа до блока, спрашивают, куда оно смотрит
 * и с какой стороны подошло. Поэтому, пока оно имеет дело с таким блоком, оно и само стоит во дворе — там же относительно блоков, что
 * и в мире. Для игры это обычный игрок у обычного блока.
 *
 * <p>Визит кончился — всё возвращается бит в бит. А если за это время игра переставила гостя сама — уложила в кровать, сдвинула
 * поршнем, — он и в мире окажется на новом месте.
 */
public final class Visit implements AutoCloseable {
	/** Стоящий на палубе после пересчёта не должен оказаться в самой палубе, блоков. */
	private static final double LIFT = 1 / 1024.0;

	private final Entity entity;
	private final Construct construct;
	private final Stance outside, inside;
	/** На какой высоте от подошвы его точка, которая встаёт на место при возвращении. */
	private final double exit;
	private final int movements;
	private boolean over;

	private Visit(Entity entity, Construct construct, double anchor, double exit) {
		this.entity = entity;
		this.construct = construct;
		this.exit = exit;
		movements = entity.movementThisTick.size();
		outside = new Stance(entity);
		Frame frame = construct.frame();
		Vec3 at = outside.position;
		Vec3 place = construct.toYard(at.x, at.y + anchor, at.z).subtract(0, anchor - LIFT, 0);
		Vec3 back = frame.turnIn(new Vec3(entity.xo - at.x, entity.yo - at.y, entity.zo - at.z));
		entity.position = place;
		entity.bb = outside.box.move(place.subtract(at));
		entity.xo = entity.xOld = place.x + back.x;
		entity.yo = entity.yOld = place.y + back.y;
		entity.zo = entity.zOld = place.z + back.z;
		entity.deltaMovement = frame.turnIn(outside.velocity);
		Vec3 look = frame.turnIn(Vec3.directionFromRotation(outside.pitch, outside.yaw));
		Stance.turn(entity, Stance.yaw(look, outside.yaw) - outside.yaw, Stance.pitch(look) - outside.pitch);
		Stance.settle(entity);
		inside = new Stance(entity);
		Constructs.of(entity.level()).visits().add(this);
	}

	/** Существо тянется к блоку. {@code null} — это блок мира или оно уже в гостях. */
	public static @Nullable Visit reach(Entity entity, BlockPos pos) {
		Construct construct = Constructs.at(entity.level(), pos);
		return construct == null || of(entity) != null ? null : new Visit(entity, construct, entity.getEyeHeight(), 0);
	}

	/** Блок сам взялся за существо: оно внутри него, на нём или на его пути. */
	public static @Nullable Visit stand(Entity entity, Construct construct) {
		double middle = entity.getBbHeight() / 2;
		return of(entity) != null ? null : new Visit(entity, construct, middle, middle);
	}

	public static @Nullable Visit of(Entity entity) {
		for (Visit visit : Constructs.of(entity.level()).visits()) {
			if (visit.entity == entity) {
				return visit;
			}
		}
		return null;
	}

	public Entity entity() {
		return entity;
	}

	/** Коробка существа в мире, даже если оно в гостях. */
	public static AABB box(Entity entity) {
		Visit visit = Yard.contains(entity.getX()) ? of(entity) : null;
		return visit == null ? entity.getBoundingBox() : visit.outside.box.move(visit.home().subtract(visit.outside.position));
	}

	/** Где его место в мире. */
	private Vec3 home() {
		Vec3 at = entity.position;
		return at == inside.position ? outside.position : construct.toWorld(at.x, at.y + exit, at.z).subtract(0, exit, 0);
	}

	/** Блок сам берётся за всех, кто рядом: на это время они в гостях разом. */
	public static void all(Level level, AABB yard, Runnable action) {
		Construct construct = Constructs.at(level, yard.minX, yard.minZ);
		if (construct == null) {
			action.run();
			return;
		}
		List<Entity> near = new ArrayList<>();
		Aboard.in(level, yard, near::add);
		List<Visit> visits = new ArrayList<>(near.size());
		for (Entity entity : near) {
			Visit visit = stand(entity, construct);
			if (visit != null) {
				visits.add(visit);
			}
		}
		try {
			action.run();
		} finally {
			visits.forEach(Visit::close);
		}
	}

	/** Делает что-то так, будто гости этого мира на миг вернулись. */
	public static void outside(Level level, Runnable action) {
		List<Visit> visits = Constructs.of(level).visits();
		if (visits.isEmpty()) {
			action.run();
			return;
		}
		List<Stance> now = new ArrayList<>(visits.size());
		for (Visit visit : visits) {
			now.add(new Stance(visit.entity));
			visit.outside.restore();
		}
		try {
			action.run();
		} finally {
			now.forEach(Stance::restore);
		}
	}

	@Override
	public void close() {
		if (over) {
			return;
		}
		over = true;
		Vec3 home = home(), at = entity.position, velocity = entity.deltaMovement;
		float yaw = entity.yRot, pitch = entity.xRot;
		boolean resized = entity.bb.getXsize() != inside.box.getXsize() || entity.bb.getYsize() != inside.box.getYsize();
		Constructs.of(construct.level()).visits().remove(this);
		while (entity.movementThisTick.size() > movements) {
			entity.movementThisTick.removeLast();
		}
		if (!Yard.contains(at.x) || entity.level() != construct.level()) {
			// игра сама отправила его в мир: там он уже на своём месте
			entity.setOldPosAndRot();
			return;
		}
		outside.restore();
		if (at != inside.position || resized) {
			entity.setPos(home.x, home.y, home.z);
			entity.levelCallback.onMove();
		}
		Frame frame = construct.frame();
		if (yaw != inside.yaw || pitch != inside.pitch) {
			Vec3 look = frame.turnOut(Vec3.directionFromRotation(pitch, yaw));
			entity.setYRot(Stance.yaw(look, outside.yaw));
			entity.setXRot(Stance.pitch(look));
		}
		if (velocity != inside.velocity) {
			entity.setDeltaMovement(frame.turnOut(velocity));
		}
	}
}
