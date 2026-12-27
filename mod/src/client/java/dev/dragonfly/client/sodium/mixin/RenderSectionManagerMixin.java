package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.client.sodium.Fleet;
import dev.dragonfly.client.sodium.Painter;
import dev.dragonfly.client.sodium.SodiumTerrain;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import java.util.ArrayList;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderSectionManager.class, remap = false)
abstract class RenderSectionManagerMixin implements SodiumTerrain.Manager {
	@Shadow
	@Final
	private ClientLevel level;
	@Shadow
	@Final
	private ChunkBuilder builder;
	@Shadow
	@Final
	private RenderRegionManager regions;
	@Shadow
	@Final
	private ChunkRenderer chunkRenderer;
	@Shadow
	@Final
	private SortBehavior sortBehavior;
	@Shadow
	@Final
	private Long2ReferenceMap<RenderSection> sectionByPosition;
	@Unique
	private @Nullable Fleet dragonfly$fleet;

	@Shadow
	private boolean upgradePendingUpdate(RenderSection section, int type) {
		throw new AssertionError();
	}

	@Override
	public @Nullable Fleet dragonfly$fleet() {
		if (dragonfly$fleet == null && chunkRenderer instanceof Painter painter) {
			dragonfly$fleet = new Fleet(level, builder, regions, sortBehavior, painter);
		}
		return dragonfly$fleet;
	}

	/** Рабочие уже остановлены, а буферы, в которых лежат и наши секции, ещё целы. */
	@Inject(method = "destroy", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/executor/ChunkBuilder;shutdown()V", shift = At.Shift.AFTER))
	private void dragonfly$close(CallbackInfo call) {
		if (dragonfly$fleet != null) {
			dragonfly$fleet.close();
			dragonfly$fleet = null;
		}
	}

	@ModifyReturnValue(method = "collectChunkBuildResults", at = @At("RETURN"))
	private ArrayList<BuilderTaskOutput> dragonfly$sift(ArrayList<BuilderTaskOutput> ready) {
		SodiumTerrain.sift(ready);
		return ready;
	}

	/**
	 * Пока секция собирается впервые, Sodium о переменах в ней забывает: в эту сетку они уже не попадут, а другую никто не закажет. Корабль,
	 * который влетел в только что пришедшие чанки, оставил бы дыры, которых не видно.
	 */
	@Inject(method = "scheduleRebuild", at = @At("TAIL"))
	private void dragonfly$remember(int x, int y, int z, boolean byPlayer, CallbackInfo call) {
		RenderSection section = sectionByPosition.get(SectionPos.asLong(x, y, z));
		if (section != null && !section.isBuilt() && section.getRunningJob() != null) {
			upgradePendingUpdate(section, ChunkUpdateTypes.REBUILD);
		}
	}
}
