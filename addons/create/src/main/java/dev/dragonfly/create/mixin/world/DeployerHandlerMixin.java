package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.kinetics.deployer.DeployerBlockEntity;
import com.zurrtum.create.content.kinetics.deployer.DeployerHandler;
import com.zurrtum.create.content.kinetics.deployer.DeployerPlayer;
import dev.dragonfly.api.Construct;
import dev.dragonfly.create.Overboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Рука размещателя: до соседа за бортом она дотягивается, а с тем, кто перед ней, имеет дело там, где его видно. */
@Mixin(value = DeployerHandler.class, remap = false)
abstract class DeployerHandlerMixin {
	@WrapMethod(method = "activate")
	private static void dragonfly$reach(DeployerPlayer player, Vec3 from, BlockPos cell, Vec3 way, DeployerBlockEntity.Mode mode, Operation<Void> original) {
		Level level = player.cast().level();
		BlockPos there = Overboard.at(level, cell);
		if (there == cell) {
			Construct.among(level, new AABB(cell).inflate(1), () -> original.call(player, from, cell, way, mode));
		} else {
			Vec3 hand = Overboard.place(level, from, there), stretch = Overboard.way(level, way, cell, there);
			Construct.among(level, new AABB(there).inflate(1), () -> original.call(player, hand, there, stretch, mode));
		}
	}

	/** Луч называет точку в мире, а блок перед рукой — на корабле. */
	@ModifyExpressionValue(method = "activateInner", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;", remap = true))
	private static BlockHitResult dragonfly$point(BlockHitResult hit, DeployerPlayer player, Vec3 from, BlockPos cell, Vec3 way, DeployerBlockEntity.Mode mode) {
		Vec3 at = Overboard.place(player.cast().level(), hit.getLocation(), cell);
		return at.equals(hit.getLocation()) ? hit : new BlockHitResult(at, hit.getDirection(), hit.getBlockPos(), hit.isInside());
	}
}
