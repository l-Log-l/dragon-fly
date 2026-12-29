package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.outliner.ItemOutline;
import dev.dragonfly.create.Frames;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = ItemOutline.class, remap = false)
abstract class ItemOutlineMixin implements Frames.Placed {
	@Shadow
	protected Vec3 pos;

	@Override
	public Vec3 dragonfly$place() {
		return pos;
	}
}
