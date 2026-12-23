package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.client.light.Glow;
import dev.dragonfly.client.render.Lean;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
	@ModifyReturnValue(method = "getPackedLightCoords", at = @At("RETURN"))
	private int dragonfly$light(int light, Entity entity, float part) {
		return entity.level() instanceof ClientLevel level ? Glow.entity(level, entity.getLightProbePosition(part), light) : light;
	}

	@Inject(method = "extractRenderState", at = @At("RETURN"))
	private void dragonfly$lean(Entity entity, EntityRenderState state, float part, CallbackInfo info) {
		((Lean) state).dragonfly$lean(Lean.of(entity));
	}
}
