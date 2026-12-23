package dev.dragonfly.client.mixin;

import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BlockEntityRenderDispatcher.class)
public interface BlockEntityRenderDispatcherAccessor {
	@Accessor("cameraPos")
	Vec3 dragonfly$camera();

	@Accessor("cameraPos")
	void dragonfly$camera(Vec3 eye);
}
