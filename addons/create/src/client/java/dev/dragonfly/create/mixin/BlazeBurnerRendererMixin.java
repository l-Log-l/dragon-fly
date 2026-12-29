package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.client.content.processing.burner.BlazeBurnerRenderer;
import com.zurrtum.create.content.processing.burner.BlazeBurnerBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;

/** Ифрит в горелке поворачивается к игроку. */
@Mixin(value = BlazeBurnerRenderer.class, remap = false)
abstract class BlazeBurnerRendererMixin {
	@WrapMethod(method = "tickAnimation")
	private static void dragonfly$look(BlazeBurnerBlockEntity burner, Operation<Void> original) {
		LocalPlayer player = Minecraft.getInstance().player;
		Construct ship = player == null || burner.getLevel() != player.level() ? null : Construct.at(player.level(), burner.getBlockPos());
		if (ship == null) {
			original.call(burner);
		} else {
			ship.reach(player, () -> original.call(burner));
		}
	}
}
