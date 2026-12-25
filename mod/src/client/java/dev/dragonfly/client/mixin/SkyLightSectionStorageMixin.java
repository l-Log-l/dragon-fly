package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.DataLayerStorageMap;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.SkyLightSectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Рядом с конструкцией чанков двора нет, там чистое небо. А игра заводит такому чанку слой из нулей, и у каждой конструкции темнело ребро,
 * которое на него смотрит: сглаживание берёт в угол все четыре клетки.
 */
@Mixin(SkyLightSectionStorage.class)
abstract class SkyLightSectionStorageMixin<M extends DataLayerStorageMap<M>> extends LayerLightSectionStorage<M> {
	private SkyLightSectionStorageMixin(LightLayer layer, LightChunkGetter chunks, M map) {
		super(layer, chunks, map);
	}

	@ModifyExpressionValue(method = "createDataLayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/SkyLightSectionStorage;lightOnInSection(J)Z"))
	private boolean dragonfly$openSky(boolean lit, long section) {
		return lit || Yard.containsChunk(SectionPos.x(section)) && chunkSource.getLevel() instanceof ClientLevel;
	}
}
