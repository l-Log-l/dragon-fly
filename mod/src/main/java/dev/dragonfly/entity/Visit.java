package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityInLevelCallback;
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
	private final Entity entity;
	private final Construct construct;
	private final Stance outside, inside;
	private final int movements;
	private final Quiet quiet;
	private boolean over;

	/** Пока существо в гостях, для игры оно стоит, где стояло: секции мира двору не чета. Но если оно исчезнет, она узнает. */
	private record Quiet(EntityInLevelCallback outside) implements EntityInLevelCallback {
		@Override
		public void onMove() {
		}

		@Override
		public void onRemove(Entity.RemovalReason reason) {
			outside.onRemove(reason);
		}
	}

	/**
	 * @param point  точка существа в мире: во дворе она будет там, где её видно
	 * @param height на какой она высоте от подошвы
	 */
	private Visit(Entity entity, Construct construct, Vec3 point, double height) {
		this.entity = entity;
		this.construct = construct;
		movements = entity.movementThisTick.size();
		outside = new Stance(entity);
		Frame frame = construct.frame();
		Vec3 at = outside.position;
		Vec3 place = construct.toYard(point).subtract(0, height - Figure.LIFT, 0);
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
		if (entity instanceof MinecartFurnace furnace) {
			furnace.push = frame.turnIn(furnace.push);
		}
		inside = new Stance(entity);
		quiet = new Quiet(entity.levelCallback);
		entity.levelCallback = quiet;
		Constructs.of(entity.level()).visits().add(this);
	}

	/** Существо смотрит на блок и тянется к нему: на месте глаза. {@code null} — это блок мира или оно уже во дворе. */
	public static @Nullable Visit reach(Entity entity, BlockPos pos) {
		return reach(entity, Constructs.at(entity.level(), pos));
	}

	/** @param construct на чей блок; {@code null} — на блок мира */
	public static @Nullable Visit reach(Entity entity, @Nullable Construct construct) {
		return construct == null || inside(entity) ? null : new Visit(entity, construct, entity.getEyePosition(), entity.getEyeHeight());
	}

	/** Во дворе ли оно уже: в гостях или потому, что там живёт. */
	private static boolean inside(Entity entity) {
		return Yard.contains(entity.getX()) || of(entity) != null;
	}

	/**
	 * Существо стоит среди блоков: идёт по палубе, попало в паутину, на него едет поршень. На месте его коробка, см. {@link Figure}.
	 *
	 * @param construct чьи это блоки; {@code null} — блоки мира, и оно уже среди них
	 */
	public static @Nullable Visit stand(Entity entity, @Nullable Construct construct) {
		if (construct == null || inside(entity)) {
			return null;
		}
		double core = Figure.core(entity);
		return new Visit(entity, construct, entity.position().add(0, core, 0), core);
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

	/** У кого оно в гостях. */
	public Construct construct() {
		return construct;
	}

	/** Коробка существа в мире, даже если оно в гостях. */
	public static AABB box(Entity entity) {
		Visit visit = Yard.contains(entity.getX()) ? of(entity) : null;
		return visit == null ? entity.getBoundingBox() : visit.outside.box.move(visit.home().subtract(visit.outside.position));
	}

	/** Где его место в мире. */
	private Vec3 home() {
		Vec3 at = entity.position;
		return at == inside.position ? outside.position : Figure.feet(construct, entity, at);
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

	/** То же для одного. */
	public static void one(Entity entity, Construct construct, Runnable action) {
		try (Visit visit = stand(entity, construct)) {
			action.run();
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
		if (entity.levelCallback == quiet) {
			entity.levelCallback = quiet.outside;
		}
		if (entity instanceof MinecartFurnace furnace) {
			furnace.push = construct.frame().turnOut(furnace.push);
		}
		while (entity.movementThisTick.size() > movements) {
			entity.movementThisTick.removeLast();
		}
		if (!Yard.contains(at.x) || entity.level() != construct.level()) {
			// игра сама отправила его в мир: там он уже на своём месте
			entity.setOldPosAndRot();
			entity.levelCallback.onMove();
			return;
		}
		outside.restore();
		if (at != inside.position || resized) {
			entity.setPos(home.x, home.y, home.z);
			Stance.settle(entity);
			entity.levelCallback.onMove();
			Walking walking = Constructs.of(construct.level()).walking();
			if (walking != null) {
				walking.stepped(entity, construct);
			}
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
