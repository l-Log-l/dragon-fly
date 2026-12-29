package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.api.behaviour.BlockEntityBehaviour;
import com.zurrtum.create.content.kinetics.press.PressingBehaviour;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Пресс давит вещи, которые лежат под ним. */
@Mixin(value = PressingBehaviour.class, remap = false)
abstract class PressingBehaviourMixin extends BlockEntityBehaviour<SmartBlockEntity> {
	private PressingBehaviourMixin(SmartBlockEntity entity) {
		super(entity);
	}

	@WrapMethod(method = "tick")
	private void dragonfly$among(Operation<Void> original) {
		Construct.among(getLevel(), new AABB(getPos().below()), original::call);
	}
}
