package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.entity.Crew;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkEntities;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Те, кто на корабле, хранятся на диске вместе с ним. */
@Mixin(EntityStorage.class)
abstract class EntityStorageMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@WrapMethod(method = "storeEntities")
	private void dragonfly$withShip(ChunkEntities<Entity> chunk, Operation<Void> original) {
		Crew.store(level, chunk, original::call);
	}
}
