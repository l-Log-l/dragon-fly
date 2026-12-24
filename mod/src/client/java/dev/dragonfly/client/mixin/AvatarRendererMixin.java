package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.content.Contents;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AvatarRenderer.class)
abstract class AvatarRendererMixin {
	/** Грави-пушку держат двумя руками и наводят, как взведённый арбалет. */
	@ModifyReturnValue(method = "getArmPose(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/client/model/HumanoidModel$ArmPose;", at = @At("RETURN"))
	private static HumanoidModel.ArmPose dragonfly$aims(HumanoidModel.ArmPose pose, Avatar avatar, ItemStack item, InteractionHand hand) {
		return hand == InteractionHand.MAIN_HAND && !avatar.swinging && item.is(Contents.GRAVITY_GUN) ? HumanoidModel.ArmPose.CROSSBOW_HOLD : pose;
	}
}
