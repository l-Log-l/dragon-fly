package dev.dragonfly.client.sodium.mixin;

import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.estimation.UploadResourceBudget;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = RenderSectionManager.class, remap = false)
public interface RenderSectionManagerAccessor {
	@Accessor("sectionByPosition")
	Long2ReferenceMap<RenderSection> dragonfly$sections();

	/** Всё, что сосчитали рабочие потоки и ещё не забрал главный. */
	@Accessor("buildResults")
	ConcurrentLinkedDeque<ChunkJobResult<? extends BuilderTaskOutput>> dragonfly$ready();

	@Invoker("submitSectionTask")
	void dragonfly$order(ChunkJobCollector collector, RenderSection section, int type, UploadResourceBudget budget, boolean blocking);
}
