package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Path.class)
abstract class PathMixin {
	/** Кролик сам смотрит, куда ведёт его путь, и прыгает туда. */
	@ModifyReturnValue(method = "getEntityPosAtNode", at = @At("RETURN"))
	private Vec3 dragonfly$seen(Vec3 at, Entity entity) {
		return Yard.contains(at.x) && !Yard.contains(entity.getX()) ? Constructs.toWorld(entity.level(), at) : at;
	}
}
