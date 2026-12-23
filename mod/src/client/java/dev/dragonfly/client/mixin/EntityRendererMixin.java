package dev.dragonfly.client.mixin;

import dev.dragonfly.client.render.Lean;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void dragonfly$lean(Entity entity, EntityRenderState state, float part, CallbackInfo info) {
		((Lean) state).dragonfly$lean(Lean.of(entity));
	}
}
