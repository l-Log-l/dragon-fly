package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.foundation.blockEntity.behaviour.ValueBox;
import dev.dragonfly.create.Frames;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** У окошка коробка отсчитана от нуля, а место — отдельно. */
@Mixin(value = ValueBox.class, remap = false)
abstract class ValueBoxMixin implements Frames.Placed {
	@Shadow
	protected BlockPos pos;

	@Override
	public Vec3 dragonfly$place() {
		return Vec3.atCenterOf(pos);
	}
}
