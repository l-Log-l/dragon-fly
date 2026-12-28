package dev.dragonfly.construct;

import dev.dragonfly.api.Blueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.JigsawReplacementProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.jspecify.annotations.Nullable;

/** Постройки из файлов игры — чертежами. */
public final class Templates {
	private Templates() {
	}

	/** @return {@code null} — такой постройки нет */
	public static @Nullable Blueprint load(ServerLevel level, Identifier structure) {
		StructureTemplate template = level.getStructureManager().get(structure).orElse(null);
		if (template == null || template.palettes.isEmpty()) {
			return null;
		}
		Blueprint plan = new Blueprint();
		Vec3i size = template.getSize(), middle = new Vec3i(size.getX() / 2, 0, size.getZ() / 2);
		StructurePlaceSettings settings = new StructurePlaceSettings();
		// бывает и несколько наборов — тот же дом из другого дерева
		for (StructureTemplate.StructureBlockInfo block : template.palettes.getFirst().blocks()) {
			// служебные блоки: на месте одних должны стоять обычные, а другие лишь помечают место
			StructureTemplate.StructureBlockInfo real = JigsawReplacementProcessor.INSTANCE.processBlock(level, BlockPos.ZERO, BlockPos.ZERO, block, block, settings);
			if (real != null && !real.state().is(Blocks.STRUCTURE_BLOCK) && !real.state().is(Blocks.STRUCTURE_VOID)) {
				plan.set(real.pos().subtract(middle), real.state(), real.nbt());
			}
		}
		return plan;
	}
}
