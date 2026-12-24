package dev.dragonfly.client.mixin;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
	/** Угол обзора по вертикали, градусов: у мира он свой, а у руки свой. */
	@Invoker("getFov")
	float dragonfly$fov(Camera camera, float part, boolean world);
}
