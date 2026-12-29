package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.kinetics.chainConveyor.ChainConveyorRidingHandler;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Кто едет, повиснув на цепи, едет и вместе с кораблём. */
@Mixin(value = ChainConveyorRidingHandler.class, remap = false)
abstract class ChainConveyorRidingHandlerMixin {
	@Shadow
	public static BlockPos ridingChainConveyor;

	@WrapMethod(method = "clientTick")
	private static void dragonfly$aboard(Minecraft mc, Operation<Void> original) {
		Construct ship = ridingChainConveyor == null || mc.player == null ? null : Construct.at(mc.level, ridingChainConveyor);
		if (ship == null) {
			original.call(mc);
			return;
		}
		ship.among(mc.player, () -> original.call(mc));
		if (ridingChainConveyor != null) {
			ship.carry(mc.player);
		}
	}
}
