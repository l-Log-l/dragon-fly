package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.contraptions.ContraptionCollider;
import com.zurrtum.create.content.contraptions.TranslatingContraption;
import dev.dragonfly.api.Construct;
import dev.dragonfly.create.Contacts;
import dev.dragonfly.create.Lift;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Во что упирается постройка корабля и кого она толкает. */
@Mixin(value = ContraptionCollider.class, remap = false)
abstract class ContraptionColliderMixin {
	@WrapMethod(method = "collideEntities")
	private static void dragonfly$among(AbstractContraptionEntity entity, Operation<Void> original) {
		Lift.carry(entity, () -> Construct.among(entity.level(), entity.getBoundingBox().inflate(2).expandTowards(0, 32, 0), () -> original.call(entity)));
	}

	@ModifyReturnValue(method = "isCollidingWithWorld", at = @At("RETURN"))
	private static boolean dragonfly$aground(boolean hit, Level level, TranslatingContraption contraption, BlockPos anchor, Direction way) {
		return hit || Contacts.aground(level, contraption, anchor, way);
	}
}
