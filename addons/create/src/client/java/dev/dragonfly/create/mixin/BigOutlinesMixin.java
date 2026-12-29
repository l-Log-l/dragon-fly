package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.foundation.block.BigOutlines;
import dev.dragonfly.create.Gaze;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Двери и скатерти Create больше своей клетки. */
@Mixin(value = BigOutlines.class, remap = false)
abstract class BigOutlinesMixin {
	@Shadow
	static BlockHitResult result;

	@WrapMethod(method = "pick")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Gaze.around(mc, () -> {
			original.call(mc);
			return result != null;
		});
	}
}
