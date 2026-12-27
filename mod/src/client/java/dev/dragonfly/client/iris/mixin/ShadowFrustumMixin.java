package dev.dragonfly.client.iris.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.irisshaders.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;
import net.irisshaders.iris.shadows.frustum.advanced.SafeZoneCullingFrustum;
import net.irisshaders.iris.shadows.frustum.fallback.BoxCullingFrustum;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Солнце, как и глаз, должно искать жителей двора там, где их корабль. Свои пирамиды Iris спрашивает мимо пирамиды игры. */
@Mixin({AdvancedShadowCullingFrustum.class, SafeZoneCullingFrustum.class, BoxCullingFrustum.class})
abstract class ShadowFrustumMixin {
	@WrapMethod(method = "isVisible")
	private boolean dragonfly$box(AABB box, Operation<Boolean> original) {
		if (!Yard.contains(box.minX)) {
			return original.call(box);
		}
		Construct construct = Constructs.at(Minecraft.getInstance().level, box.minX, box.minZ);
		return construct != null && original.call(construct.toWorld(box));
	}
}
