package dev.dragonfly.gametest.mixin;

import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Player.class)
public interface PlayerAccessor {
	@Invoker("maybeBackOffFromEdge")
	Vec3 dragonfly$sneak(Vec3 motion, MoverType mover);
}
