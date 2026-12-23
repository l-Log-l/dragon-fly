package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Overlap;
import dev.dragonfly.mixin.LevelAccessor;
import dev.dragonfly.yard.Yard;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** Кто у блоков конструкции. Плита, воронка или поршень ищут существ вокруг себя, во дворе, а те — в мире. */
public final class Aboard {
	/** Существ выше этого, блоков, на накренённой палубе ищут, только если они задевают место и своей прямой коробкой. */
	private static final double TALL = 3;

	private Aboard() {
	}

	/** Все из мира, кого задевает эта коробка двора. */
	public static void in(Level level, AABB yard, Consumer<Entity> then) {
		Construct construct = Constructs.at(level, (yard.minX + yard.maxX) / 2, (yard.minZ + yard.maxZ) / 2);
		if (construct == null) {
			return;
		}
		// на накренённой палубе голова среди блоков не там, где её коробка в мире
		double upright = construct.frame().turnOut(Figure.up(construct).getUnitVec3()).y, aside = TALL * Math.sqrt(Math.max(1 - upright * upright, 0));
		for (Entity entity : level.getEntities((Entity) null, construct.toWorld(yard).inflate(aside), entity -> !Yard.contains(entity.getX()))) {
			if (Figure.of(construct, entity).intersects(yard)) {
				then.accept(entity);
			}
		}
		for (Visit visit : Constructs.of(level).visits()) {
			if (Figure.of(construct, visit.entity()).intersects(yard)) {
				then.accept(visit.entity());
			}
		}
	}

	/** Те, кто живёт во дворе и задет этой коробкой мира: рамки и картины конструкций, что рядом. */
	public static void fixed(Level level, AABB world, Consumer<Entity> then) {
		for (Construct construct : Constructs.of(level).near(world)) {
			((LevelAccessor) level).dragonfly$entities().get(construct.toYard(world), entity -> {
				if (Walking.stays(entity) && Overlap.touches(construct.frame(), world, entity.getBoundingBox().move(construct.zero.multiply(-1)))) {
					then.accept(entity);
				}
			});
		}
	}
}
