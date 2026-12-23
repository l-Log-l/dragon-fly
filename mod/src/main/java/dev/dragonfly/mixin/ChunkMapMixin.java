package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	@Shadow
	@Final
	private ServerLevel level;
	/** 1 — чанк записан на диск. */
	@Shadow
	@Final
	private Long2ByteMap chunkTypeCache;

	/** Генератор во дворе ничего не строит: новый чанк сразу готов и пуст. */
	@Inject(method = "createEmptyChunk", at = @At("HEAD"), cancellable = true)
	private void dragonfly$emptyYard(ChunkPos pos, CallbackInfoReturnable<ChunkAccess> result) {
		if (Yard.containsChunk(pos.x)) {
			ImposterProtoChunk chunk = new ImposterProtoChunk(new LevelChunk(level, pos), false);
			// обёртка заводит и свои секции, хотя всегда отвечает теми, что внутри: это половина памяти пустого чанка
			Arrays.fill(chunk.sections, null);
			result.setReturnValue(chunk);
		}
	}

	/** Чтобы ожить, обычный чанк ждёт соседей. */
	@ModifyVariable(method = "getChunkRangeFuture", at = @At("HEAD"), argsOnly = true)
	private int dragonfly$alone(int range, @Local(argsOnly = true) ChunkHolder chunk) {
		return Yard.containsChunk(chunk.getPos().x) ? 0 : range;
	}

	/** На нетронутом месте двора читать нечего, а само чтение завело бы на диске пустой файл. */
	@Inject(method = "readChunk", at = @At("HEAD"), cancellable = true)
	private void dragonfly$untouched(ChunkPos pos, CallbackInfoReturnable<CompletableFuture<Optional<CompoundTag>>> result) {
		if (ServerConstructs.untouched(level, pos)) {
			result.setReturnValue(CompletableFuture.completedFuture(Optional.empty()));
		}
	}

	/** Пустой сосед конструкции на диске не нужен, если его там и не было. */
	@Inject(method = "save", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;getPersistedStatus()Lnet/minecraft/world/level/chunk/status/ChunkStatus;"), cancellable = true)
	private void dragonfly$nothingToSave(ChunkAccess chunk, CallbackInfoReturnable<Boolean> result) {
		if (Yard.containsChunk(chunk.getPos().x) && chunkTypeCache.get(chunk.getPos().toLong()) != 1 && dragonfly$empty(chunk)) {
			result.setReturnValue(false);
		}
	}

	@Unique
	private boolean dragonfly$empty(ChunkAccess chunk) {
		for (int i = 0; i < chunk.getSectionsCount(); i++) {
			DataLayer light = level.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(i)));
			if (!chunk.getSection(i).hasOnlyAir() || light != null && !light.isEmpty()) {
				return false;
			}
		}
		return true;
	}

	/** Огонь и лава расходятся только рядом с игроками; те — в мире, а корабль — во дворе. */
	@ModifyVariable(method = "anyPlayerCloseEnoughTo", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$inWorld(BlockPos pos) {
		return Yard.contains(pos) ? BlockPos.containing(Constructs.toWorld(level, Vec3.atCenterOf(pos))) : pos;
	}

	/** Чанк двора видят те, кто видит его конструкцию. Дальше игра сама шлёт им блоки, свет и сущностей. */
	@Inject(method = "isChunkTracked", at = @At("HEAD"), cancellable = true)
	private void dragonfly$seesYard(ServerPlayer player, int chunkX, int chunkZ, CallbackInfoReturnable<Boolean> result) {
		if (Yard.containsChunk(chunkX)) {
			result.setReturnValue(ServerConstructs.of(level).sees(player, chunkX, chunkZ) && !player.connection.chunkSender.isPending(ChunkPos.asLong(chunkX, chunkZ)));
		}
	}
}
