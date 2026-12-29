package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.zurrtum.create.client.foundation.sound.SoundScape;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Гул механизмов звучит из середины между ними, а они бывают и на корабле, и на земле разом. */
@Mixin(value = SoundScape.class, remap = false)
abstract class SoundScapeMixin {
	@ModifyExpressionValue(method = "determineMeanPos", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/catnip/math/VecHelper;getCenterOf"))
	private Vec3 dragonfly$ashore(Vec3 place) {
		return Construct.toWorld(Minecraft.getInstance().level, place);
	}
}
