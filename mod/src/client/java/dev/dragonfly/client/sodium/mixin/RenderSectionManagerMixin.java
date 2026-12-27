package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.client.sodium.SodiumTerrain;
import it.unimi.dsi.fastutil.longs.Long2ReferenceMap;
import java.util.ArrayList;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = RenderSectionManager.class, remap = false)
abstract class RenderSectionManagerMixin {
	@Shadow
	@Final
	private Long2ReferenceMap<RenderSection> sectionByPosition;

	@Shadow
	private boolean upgradePendingUpdate(RenderSection section, int type) {
		throw new AssertionError();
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
