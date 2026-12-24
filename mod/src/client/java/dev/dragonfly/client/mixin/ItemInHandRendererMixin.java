package dev.dragonfly.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.Muzzle;
import dev.dragonfly.content.Contents;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class ItemInHandRendererMixin {
	@Inject(method = "renderHandsWithItems", at = @At("HEAD"))
	private void dragonfly$hands(float part, PoseStack pose, SubmitNodeCollector to, LocalPlayer player, int light, CallbackInfo info) {
		Muzzle.hands(pose.last());
	}

	@Inject(method = "renderItem", at = @At("HEAD"))
	private void dragonfly$muzzle(LivingEntity who, ItemStack item, ItemDisplayContext how, PoseStack pose, SubmitNodeCollector to, int light, CallbackInfo info) {
		if (item.is(Contents.GRAVITY_GUN) && how.firstPerson() && how.leftHand() == (who.getMainArm() == HumanoidArm.LEFT)) {
			Muzzle.held(pose.last(), how.leftHand());
		}
	}
}
