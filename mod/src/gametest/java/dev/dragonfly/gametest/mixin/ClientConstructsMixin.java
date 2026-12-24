package dev.dragonfly.gametest.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.gametest.client.Late;
import dev.dragonfly.net.MotionPayload;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ClientConstructs.class, remap = false)
abstract class ClientConstructsMixin {
	@WrapMethod(method = "motion")
	private void dragonfly$late(MotionPayload payload, Operation<Void> original) {
		Late.pass(() -> original.call(payload));
	}
}
