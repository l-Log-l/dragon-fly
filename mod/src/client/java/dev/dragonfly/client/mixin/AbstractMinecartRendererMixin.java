package dev.dragonfly.client.mixin;

import dev.dragonfly.entity.Rails;
import net.minecraft.client.renderer.entity.AbstractMinecartRenderer;
import net.minecraft.client.renderer.entity.state.MinecartRenderState;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractMinecartRenderer.class)
abstract class AbstractMinecartRendererMixin {
	/** На рельсах корабля вагонетка рисуется во дворе, как рамка на его стене: уклон, поворот и крен берутся у самих рельсов. */
	@Inject(method = "oldExtractState", at = @At("HEAD"))
	private static void dragonfly$aboard(AbstractMinecart cart, OldMinecartBehavior behavior, MinecartRenderState state, float part, CallbackInfo info) {
		Vec3 at = Rails.shown(cart, new Vec3(state.x, state.y, state.z));
		if (at != null) {
			state.x = at.x;
			state.y = at.y;
			state.z = at.z;
		}
	}
}
