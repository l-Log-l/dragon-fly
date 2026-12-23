package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Course;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.HarvestFarmland;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(HarvestFarmland.class)
abstract class HarvestFarmlandMixin {
	/** Грядки ищут вокруг самого фермера. */
	@WrapMethod(method = "checkExtraStartConditions(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/npc/villager/Villager;)Z")
	private boolean dragonfly$onDeck(ServerLevel level, Villager body, Operation<Boolean> original) {
		return Course.among(body, () -> original.call(level, body));
	}
}
