package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.outliner.LineOutline;
import dev.dragonfly.create.Frames;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = LineOutline.class, remap = false)
abstract class LineOutlineMixin implements Frames.Placed {
	@Shadow
	@Final
	protected Vector3d start;

	@Override
	public Vec3 dragonfly$place() {
		return new Vec3(start.x, start.y, start.z);
	}
}
