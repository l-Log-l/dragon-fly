package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.zurrtum.create.client.content.contraptions.ContraptionColliderClient;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import dev.dragonfly.api.Construct;
import dev.dragonfly.create.Lift;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Игрок стоит на лопастях корабля и упирается в них у себя, а серверу говорит, как он движется в мире. */
@Mixin(value = ContraptionColliderClient.class, remap = false)
abstract class ContraptionColliderClientMixin {
	@WrapMethod(method = "collideEntities")
	private static void dragonfly$among(AbstractContraptionEntity entity, Operation<Void> original) {
		Lift.carry(entity, () -> Construct.among(entity.level(), entity.getBoundingBox().inflate(2).expandTowards(0, 32, 0), () -> original.call(entity)));
	}

	@ModifyArg(method = "collideEntities", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/infrastructure/packet/c2s/ClientMotionPacket;<init>"), index = 0)
	private static Vec3 dragonfly$ashore(Vec3 motion, @Local(argsOnly = true) AbstractContraptionEntity entity) {
		Construct ship = Construct.at(entity.level(), entity.blockPosition());
		return ship == null ? motion : ship.turnToWorld(motion);
	}
}
