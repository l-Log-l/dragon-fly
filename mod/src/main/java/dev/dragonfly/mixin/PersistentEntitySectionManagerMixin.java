package dev.dragonfly.mixin;

import dev.dragonfly.entity.Crew;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PersistentEntitySectionManager.class)
abstract class PersistentEntitySectionManagerMixin {
	@Shadow
	@Final
	private EntityPersistentStorage<?> permanentStorage;

	/** Чанк уходит на диск, а корабль над ним остаётся: его команда не уйдёт вместе с чанком. */
	@Inject(method = "processChunkUnload", at = @At("HEAD"))
	private void dragonfly$remain(long chunk, CallbackInfoReturnable<Boolean> result) {
		if (permanentStorage instanceof EntityStorage storage) {
			Crew.remain(storage.level, chunk);
		}
	}
}
