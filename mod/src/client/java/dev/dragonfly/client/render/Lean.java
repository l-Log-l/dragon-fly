package dev.dragonfly.client.render;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Ride;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** Существа ходят прямо, как бы ни кренилась палуба. А узел на заборе и спящий в кровати кренятся вместе с ней. */
public interface Lean {
	@Nullable Quaternionf dragonfly$lean();

	void dragonfly$lean(@Nullable Quaternionf turn);

	static @Nullable Quaternionf of(EntityRenderState state) {
		return ((Lean) state).dragonfly$lean();
	}

	static @Nullable Quaternionf of(Entity entity) {
		Construct with = null;
		if (entity instanceof LeashFenceKnotEntity) {
			with = Ride.host(entity);
		} else if (entity instanceof LivingEntity living && living.isSleeping()) {
			with = living.getSleepingPos().map(bed -> Constructs.at(entity.level(), bed)).orElse(null);
		}
		return with == null ? null : new Quaternionf(with.frame().turn());
	}
}
