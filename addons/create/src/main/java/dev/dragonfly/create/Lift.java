package dev.dragonfly.create;

import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import dev.dragonfly.api.Construct;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Лифт на накренённом корабле. Create держит пассажира только поперёк площадки, и вдоль неё его стаскивала бы тяжесть: на палубе, как бы она ни
 * накренилась, не скользят, и здесь тоже не должны. А поднимает Create скоростью, но трение игры гасит всё, что в ней горизонтально: в ровном лифте
 * это лишь собственный шаг, а в накренённом — и часть подъёма. Эту часть пассажир получает не скоростью, а сдвигом.
 */
public final class Lift {
	/** Быстрее площадки на столько, блоков за тик, — значит, прыгнул. */
	private static final double JUMP = 0.05;
	/** Столько скорости оставляет падающему воздух игры. */
	private static final double DRAG = 0.98;
	/** Сколько подъёма каждый уже получил сдвигом: перед следующим счётом Create обязан увидеть скорость целиком. */
	private static final Map<Entity, Vec3> GIVEN = new WeakHashMap<>(), GIVEN_HERE = new WeakHashMap<>();
	private static final ThreadLocal<Set<Entity>> STANDING = new ThreadLocal<>();

	private Lift() {
	}

	/** Стоит на постройке — и с ним сейчас разбираются. */
	public static void stands(Entity entity) {
		Set<Entity> standing = STANDING.get();
		if (standing != null) {
			standing.add(entity);
		}
	}

	/** @param collide как Create сталкивает с этой постройкой всех, кто рядом */
	public static void carry(AbstractContraptionEntity lift, Runnable collide) {
		Construct ship = Construct.at(lift.level(), lift.blockPosition());
		if (ship == null) {
			collide.run();
			return;
		}
		Map<Entity, Vec3> given = lift.level().isClientSide() ? GIVEN_HERE : GIVEN;
		for (Entity entity : List.copyOf(lift.collidingEntities.keySet())) {
			Vec3 aside = given.remove(entity);
			if (aside != null) {
				entity.setDeltaMovement(entity.getDeltaMovement().add(aside));
			}
		}
		Set<Entity> standing = new LinkedHashSet<>();
		STANDING.set(standing);
		try {
			collide.run();
		} finally {
			STANDING.remove();
		}
		for (Entity entity : new ArrayList<>(standing)) {
			double rise = lift.getContactPointMotion(ship.toYard(entity.position())).y;
			if (ship.turnToYard(entity.getDeltaMovement()).y > rise + JUMP) {
				continue;
			}
			// тяжесть этого тика: поперёк площадки её уже держит она сама
			Vec3 up = ship.turnToWorld(new Vec3(0, 1, 0)), weight = new Vec3(0, -DRAG * entity.getGravity(), 0), aside = up.scale(rise).multiply(1, 0, 1);
			entity.setDeltaMovement(entity.getDeltaMovement().subtract(weight.subtract(up.scale(weight.dot(up)))).subtract(aside));
			if (aside.lengthSqr() > 1e-10) {
				entity.setPos(entity.position().add(aside));
				given.put(entity, aside);
			}
		}
	}
}
