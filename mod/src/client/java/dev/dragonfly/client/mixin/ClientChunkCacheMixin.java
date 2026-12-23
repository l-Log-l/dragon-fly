package dev.dragonfly.client.mixin;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.yard.Yard;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** У клиента место есть только для чанков вокруг игрока, остальные он отбрасывает. Чанки двора живут у конструкций. */
@Mixin(ClientChunkCache.class)
abstract class ClientChunkCacheMixin {
	@Shadow
	@Final
	private ClientLevel level;
	@Shadow
	@Final
	private LevelChunk emptyChunk;

	@Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardChunk(int x, int z, ChunkStatus status, boolean orEmpty, CallbackInfoReturnable<LevelChunk> result) {
		if (Yard.containsChunk(x)) {
			LevelChunk chunk = ClientConstructs.of(level).chunk(x, z);
			result.setReturnValue(chunk == null && orEmpty ? emptyChunk : chunk);
		}
	}

	@Inject(method = "replaceWithPacketData", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardArrives(int x, int z, FriendlyByteBuf blocks, Map<Heightmap.Types, long[]> heights,
			Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> blockEntities, CallbackInfoReturnable<LevelChunk> result) {
		if (Yard.containsChunk(x)) {
			result.setReturnValue(ClientConstructs.of(level).receive(x, z, blocks, heights, blockEntities));
		}
	}

	@Inject(method = "drop", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardLeaves(ChunkPos pos, CallbackInfo call) {
		if (Yard.containsChunk(pos.x)) {
			ClientConstructs.of(level).drop(pos);
			call.cancel();
		}
	}

	@Inject(method = "replaceBiomes", at = @At("HEAD"), cancellable = true)
	private void dragonfly$yardBiomes(int x, int z, FriendlyByteBuf biomes, CallbackInfo call) {
		if (Yard.containsChunk(x)) {
			LevelChunk chunk = ClientConstructs.of(level).chunk(x, z);
			if (chunk != null) {
				chunk.replaceBiomes(biomes);
			}
			call.cancel();
		}
	}
}
