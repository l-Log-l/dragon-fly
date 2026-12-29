package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.zurrtum.create.content.fluids.hosePulley.HosePulleyBlockEntity;
import com.zurrtum.create.content.fluids.hosePulley.HosePulleyFluidHandler;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** …и качает из него. */
@Mixin(value = HosePulleyFluidHandler.class, remap = false)
abstract class HosePulleyFluidHandlerMixin {
	@Shadow
	@Final
	private HosePulleyBlockEntity be;

	@ModifyExpressionValue(method = {"canInsert", "getStack", "markDirty"}, at = @At(value = "INVOKE", target = "Ljava/util/function/Supplier;get()Ljava/lang/Object;"))
	private Object dragonfly$overboard(Object answer) {
		return answer instanceof BlockPos cell ? Overboard.at(be.getLevel(), cell) : answer;
	}
}
