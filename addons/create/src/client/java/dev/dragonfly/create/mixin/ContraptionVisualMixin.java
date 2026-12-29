package dev.dragonfly.create.mixin;

import com.zurrtum.create.client.content.contraptions.render.ContraptionVisual;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Свет на постройку Flywheel берёт из мира вокруг неё: значит, из того места, где корабль. */
@Mixin(value = ContraptionVisual.class, remap = false)
abstract class ContraptionVisualMixin {
	@ModifyVariable(method = "checkAndUpdateLightSections", at = @At("STORE"))
	private AABB dragonfly$ashore(AABB box) {
		Minecraft mc = Minecraft.getInstance();
		Construct ship = mc.level == null ? null : Construct.at(mc.level, BlockPos.containing(box.getCenter()));
		return ship == null ? box : ship.toWorld(box);
	}
}
