package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.outliner.AABBOutline;
import dev.dragonfly.create.Frames;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = AABBOutline.class, remap = false)
abstract class AABBOutlineMixin implements Frames.Placed {
	@Shadow
	protected AABB bb;

	@Override
	public Vec3 dragonfly$place() {
		return bb.getCenter();
	}
}
