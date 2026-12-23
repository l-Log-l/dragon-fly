package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.entity.Recall;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.component.LodestoneTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Магнетит уехал на корабле или сошёл с него на берег: компас ведёт к нему и на новом месте. */
@Mixin(LodestoneTracker.class)
abstract class LodestoneTrackerMixin {
	@Shadow
	@Final
	private Optional<GlobalPos> target;

	@ModifyReturnValue(method = "tick", at = @At("RETURN"))
	private LodestoneTracker dragonfly$moved(LodestoneTracker now, ServerLevel level) {
		if (now.target().isPresent() || target.isEmpty()) {
			return now;
		}
		BlockPos there = Recall.lodestone(level, target.get().pos());
		return there == null ? now : new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), there)), true);
	}
}
