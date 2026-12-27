package dev.dragonfly.client.sodium.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.client.sodium.SodiumTerrain;
import java.util.ArrayList;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = RenderSectionManager.class, remap = false)
abstract class RenderSectionManagerMixin {
	@ModifyReturnValue(method = "collectChunkBuildResults", at = @At("RETURN"))
	private ArrayList<BuilderTaskOutput> dragonfly$sift(ArrayList<BuilderTaskOutput> ready) {
		SodiumTerrain.sift(ready);
		return ready;
	}
}
