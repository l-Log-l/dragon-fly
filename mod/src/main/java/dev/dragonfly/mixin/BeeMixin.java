package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.animal.bee.Bee;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Bee.class)
abstract class BeeMixin {
	/** Пчела летит к улью: выше он её или ниже и далеко ли. */
	@WrapMethod(method = "pathfindRandomlyTowards")
	private void dragonfly$towards(BlockPos to, Operation<Void> original) {
		Bee bee = (Bee) (Object) this;
		Course.among(bee, () -> original.call(Course.local(bee, to)));
	}
}
