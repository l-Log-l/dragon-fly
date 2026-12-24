package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.dragonfly.yard.Yard;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Место новой конструкции готовится без ожидания, и оба шага света попадают в один заход. Там «чанк ещё не освещён» от первого
 * выполнилось бы последним и погасило бы лампы. Новому чанку оно ничего не меняет: он и так не освещён.
 */
@Mixin(ThreadedLevelLightEngine.class)
abstract class ThreadedLevelLightEngineMixin {
	@WrapWithCondition(method = "method_51284", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/lighting/LevelLightEngine;setLightEnabled(Lnet/minecraft/world/level/ChunkPos;Z)V"))
	private boolean dragonfly$notAfterLight(LevelLightEngine engine, ChunkPos pos, boolean lighted) {
		return lighted || !Yard.containsChunk(pos.x);
	}
}
