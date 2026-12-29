package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.zurrtum.create.content.fluids.OpenEndedPipe;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Труба, открытая за борт, берёт воду из моря и льёт её туда же. */
@Mixin(value = OpenEndedPipe.class, remap = false)
abstract class OpenEndedPipeMixin {
	@Shadow
	private Level world;

	@ModifyExpressionValue(method = {"removeFluidFromSpace", "provideFluidToSpace"}, at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
			target = "Lcom/zurrtum/create/content/fluids/OpenEndedPipe;outputPos:Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$overboard(BlockPos cell) {
		return world == null ? cell : Overboard.at(world, cell);
	}
}
