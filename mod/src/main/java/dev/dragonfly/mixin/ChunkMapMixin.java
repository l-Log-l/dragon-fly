package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	@Shadow
	@Final
	private ServerLevel level;

	/** Генератор во дворе ничего не строит: новый чанк сразу готов и пуст. */
	@Inject(method = "createEmptyChunk", at = @At("HEAD"), cancellable = true)
	private void dragonfly$emptyYard(ChunkPos pos, CallbackInfoReturnable<ChunkAccess> result) {
		if (Yard.containsChunk(pos.x)) {
			result.setReturnValue(new ImposterProtoChunk(new LevelChunk(level, pos), false));
		}
	}

	/** Чанк двора видят те, кто видит его конструкцию. Дальше игра сама шлёт им блоки, свет и сущностей. */
	@Inject(method = "isChunkTracked", at = @At("HEAD"), cancellable = true)
	private void dragonfly$seesYard(ServerPlayer player, int chunkX, int chunkZ, CallbackInfoReturnable<Boolean> result) {
		if (Yard.containsChunk(chunkX)) {
			result.setReturnValue(ServerConstructs.of(level).sees(player, chunkX, chunkZ) && !player.connection.chunkSender.isPending(ChunkPos.asLong(chunkX, chunkZ)));
		}
	}
}
