package dev.dragonfly.client.mixin;

import dev.dragonfly.client.render.Lean;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderState.class)
abstract class EntityRenderStateMixin implements Lean {
	@Unique
	private @Nullable Quaternionf dragonfly$lean;

	@Override
	public @Nullable Quaternionf dragonfly$lean() {
		return dragonfly$lean;
	}

	@Override
	public void dragonfly$lean(@Nullable Quaternionf turn) {
		dragonfly$lean = turn;
	}
}
