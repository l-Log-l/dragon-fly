package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Stowaways;
import java.util.List;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
	@Shadow
	@Final
	private ServerLevel level;

	/** Перед сушей — корабли: в тёмном трюме заводятся те же, кто и в тёмном доме. После суши счёт мобов из памяти метода уже стёрт. */
	@Inject(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;J)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;collectSpawningChunks(Ljava/util/List;)V"))
	private void dragonfly$stowaways(ProfilerFiller profiler, long passed, CallbackInfo info, @Local NaturalSpawner.SpawnState state, @Local(ordinal = 0) List<MobCategory> categories) {
		Stowaways.board(level, state, categories);
	}
}
