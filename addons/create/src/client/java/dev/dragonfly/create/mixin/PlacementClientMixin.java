package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.catnip.placement.PlacementClient;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Стрелка у прицела показывает, в какой стороне встанет блок. */
@Mixin(value = PlacementClient.class, remap = false)
abstract class PlacementClientMixin {
	@ModifyArg(method = "drawDirectionIndicator", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/catnip/math/VecHelper;projectToPlayerView"))
	private static Vec3 dragonfly$seen(Vec3 place) {
		return Construct.toWorld(Minecraft.getInstance().level, place);
	}
}
