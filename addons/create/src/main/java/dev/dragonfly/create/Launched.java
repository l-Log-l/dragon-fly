package dev.dragonfly.create;

import com.zurrtum.create.catnip.data.Pair;
import com.zurrtum.create.content.logistics.depot.EjectorItemEntity;
import dev.dragonfly.api.Construct;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Вещь, которую катапульта бросила на другой конец корабля. Пока летит, она живёт во дворе: дуга и цель посчитаны от самой катапульты, и корабль под ними может
 * лететь и крениться. Долетела или промахнулась — дальше это обычная вещь в мире.
 */
public final class Launched {
	private Launched() {
	}

	/** Дальше она сама по себе. */
	public static void free(EjectorItemEntity one) {
		if (!(one.level() instanceof ServerLevel level) || one.isRemoved() || Construct.at(level, one.blockPosition()) == null) {
			return;
		}
		Vec3 at = one.position(), way = one.getDeltaMovement();
		ItemEntity thing = new ItemEntity(level, at.x, at.y, at.z, one.getItem().copy(), way.x, way.y, way.z);
		thing.setDefaultPickUpDelay();
		one.discard();
		level.addFreshEntity(thing);
	}

	/** Корабля сейчас не станет: всё, что над ним летит, упадёт. */
	static void fold(Construct ship) {
		if (ship.level() instanceof ServerLevel level) {
			for (EjectorItemEntity one : level.getEntitiesOfClass(EjectorItemEntity.class, ship.yard().inflate(32), one -> Construct.at(level, one.blockPosition()) == ship)) {
				if (one.earlyTarget == null && one.launcher != null) {
					Vec3 now = one.getLaunchedItemLocation(one.progress);
					one.setPos(now.x, now.y, now.z);
				}
				free(one);
			}
		}
	}

	public static void relocated(EjectorItemEntity one, UnaryOperator<BlockPos> moved) {
		BlockPos from = one.blockPosition(), to = moved.apply(from);
		if (to.equals(from) || !(one.level() instanceof ServerLevel level)) {
			return;
		}
		Vec3 by = Vec3.atLowerCornerOf(to.subtract(from));
		Vec3 at = one.position().add(by);
		one.setPos(at.x, at.y, at.z);
		one.setOldPosAndRot();
		if (one.earlyTarget != null) {
			BlockPos target = one.earlyTarget.getSecond(), there = moved.apply(target);
			one.earlyTarget = there.equals(target) ? null : Pair.of(one.earlyTarget.getFirst().add(by), there);
		}
		level.getChunkSource().removeEntity(one);
		if (level.getEntity(one.getId()) == one) {
			level.getChunkSource().addEntity(one);
		}
	}
}
