package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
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
import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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
	@Shadow
	@Final
	private PoiManager poiManager;

	@Shadow
	private ChunkAccess createEmptyChunk(ChunkPos pos) {
		throw new AssertionError();
	}

	/**
	 * Место новой конструкции готово сразу. Любой другой чанк идёт через общую очередь фоновых потоков, и не раз: пока они строят мир,
	 * сервер ждал бы пустого чанка секунду. А на нетронутом месте ни читать, ни строить нечего.
	 */
	@Inject(method = "runGenerationTask", at = @At("HEAD"), cancellable = true)
	private void dragonfly$outOfTurn(ChunkGenerationTask task, CallbackInfo info) {
		if (ServerConstructs.untouched(level, task.getCenter().getPos())) {
			dragonfly$run(task);
			info.cancel();
		}
	}

	@Unique
	private static void dragonfly$run(ChunkGenerationTask task) {
		CompletableFuture<?> waiting = task.runUntilWait();
		if (waiting != null) {
			waiting.thenRun(() -> dragonfly$run(task));
		}
	}

	@Inject(method = "applyStep", at = @At("HEAD"), cancellable = true)
	private void dragonfly$emptyAtOnce(GenerationChunkHolder holder, ChunkStep step, StaticCache2D<GenerationChunkHolder> cache, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> result) {
		if (step.targetStatus() == ChunkStatus.EMPTY && ServerConstructs.untouched(level, holder.getPos())) {
			poiManager.prefetch(holder.getPos());
			result.setReturnValue(CompletableFuture.completedFuture(createEmptyChunk(holder.getPos())));
		}
	}

	/** Свет получил свои задания по порядку, и блоки, что поставят следом, он учтёт после них: ждать его незачем. */
	@ModifyReturnValue(method = "applyStep", at = @At("RETURN"))
	private CompletableFuture<ChunkAccess> dragonfly$lightLater(CompletableFuture<ChunkAccess> lit, @Local(argsOnly = true) GenerationChunkHolder holder, @Local(argsOnly = true) ChunkStep step) {
		boolean light = step.targetStatus() == ChunkStatus.INITIALIZE_LIGHT || step.targetStatus() == ChunkStatus.LIGHT;
		return light && ServerConstructs.untouched(level, holder.getPos()) ? CompletableFuture.completedFuture(holder.getChunkIfPresentUnchecked(step.targetStatus().getParent())) : lit;
	}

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
		return Constructs.place(level, pos);
	}

	/** Чанк двора видят те, кто видит его конструкцию. Дальше игра сама шлёт им блоки, свет и сущностей. */
	@Inject(method = "isChunkTracked", at = @At("HEAD"), cancellable = true)
	private void dragonfly$seesYard(ServerPlayer player, int chunkX, int chunkZ, CallbackInfoReturnable<Boolean> result) {
		if (Yard.containsChunk(chunkX)) {
			result.setReturnValue(ServerConstructs.of(level).sees(player, chunkX, chunkZ) && !player.connection.chunkSender.isPending(ChunkPos.asLong(chunkX, chunkZ)));
		}
	}
}
