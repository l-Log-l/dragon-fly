package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Crew;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkEntities;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Те, кто на корабле, хранятся на диске вместе с ним. */
@Mixin(EntityStorage.class)
abstract class EntityStorageMixin {
	@Shadow
	@Final
	private ServerLevel level;
	/** Чанки, про которые игра уже знает, что на диске в них никого. */
	@Shadow
	@Final
	private LongSet emptyChunks;

	@Inject(method = "loadEntities", at = @At("HEAD"))
	private void dragonfly$untouched(ChunkPos pos, CallbackInfoReturnable<CompletableFuture<ChunkEntities<Entity>>> result) {
		if (ServerConstructs.untouched(level, pos)) {
			emptyChunks.add(pos.toLong());
		}
	}

	@WrapMethod(method = "storeEntities")
	private void dragonfly$withShip(ChunkEntities<Entity> chunk, Operation<Void> original) {
		Crew.store(level, chunk, original::call);
	}
}
