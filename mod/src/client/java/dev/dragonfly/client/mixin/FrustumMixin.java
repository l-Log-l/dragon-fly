package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

/** Видно ли это место двора. Об этом спрашивают и сама игра, и моды: про рамку, частицу или свою блок-сущность. */
@Mixin(Frustum.class)
abstract class FrustumMixin {
	@WrapMethod(method = "isVisible")
	private boolean dragonfly$box(AABB box, Operation<Boolean> original) {
		if (!Yard.contains(box.minX)) {
			return original.call(box);
		}
		Construct construct = Constructs.at(Minecraft.getInstance().level, box.minX, box.minZ);
		return construct != null && original.call(construct.toWorld(box));
	}

	@WrapMethod(method = "pointInFrustum")
	private boolean dragonfly$point(double x, double y, double z, Operation<Boolean> original) {
		if (!Yard.contains(x)) {
			return original.call(x, y, z);
		}
		Vec3 at = Constructs.toWorld(Minecraft.getInstance().level, x, y, z);
		return !Yard.contains(at.x) && original.call(at.x, at.y, at.z);
	}
}
