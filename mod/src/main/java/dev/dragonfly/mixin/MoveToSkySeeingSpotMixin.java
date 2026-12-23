package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.MoveToSkySeeingSpot;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(MoveToSkySeeingSpot.class)
abstract class MoveToSkySeeingSpotMixin {
	/** Не выше ли крыша над этой клеткой его самого. */
	@WrapMethod(method = "hasNoBlocksAbove")
	private static boolean dragonfly$onDeck(ServerLevel level, LivingEntity body, BlockPos pos, Operation<Boolean> original) {
		return Course.among(body, pos, () -> original.call(level, body, pos));
	}
}
