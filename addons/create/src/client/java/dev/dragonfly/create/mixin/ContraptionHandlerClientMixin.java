package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.content.contraptions.ContraptionHandlerClient;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import dev.dragonfly.create.Overboard;
import dev.dragonfly.create.Reach;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Рука достаёт и до того, что движется на корабле: до сиденья на карусели, до сундука на поршне. */
@Mixin(value = ContraptionHandlerClient.class, remap = false)
abstract class ContraptionHandlerClientMixin {
	@WrapMethod(method = "rayTraceContraption")
	private static BlockHitResult dragonfly$aboard(Vec3 origin, Vec3 target, AbstractContraptionEntity entity, Operation<BlockHitResult> original) {
		BlockPos home = entity.blockPosition();
		return original.call(Overboard.place(entity.level(), origin, home), Overboard.place(entity.level(), target, home), entity);
	}

	@WrapOperation(method = "rightClickingOnContraptionsGetsHandledLocally", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/AABB;intersects(Lnet/minecraft/world/phys/AABB;)Z", remap = true))
	private static boolean dragonfly$near(AABB contraption, AABB around, Operation<Boolean> original) {
		return original.call(contraption, Reach.beside(contraption, around));
	}
}
