package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Сидящий подбирает то, что лежит вокруг него и вокруг того, на чём он сидит. Сиденье корабля стоит во дворе, и коробка на двоих вышла бы в тридцать
 * миллионов блоков длиной: искать в ней пришлось бы каждый тик, и игра вставала бы.
 */
@Mixin(Player.class)
abstract class PlayerSeatMixin {
	@WrapOperation(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"))
	private AABB dragonfly$seat(Entity seat, Operation<AABB> original) {
		AABB box = original.call(seat);
		if (!Yard.contains(seat.getX()) || Yard.contains(((Player) (Object) this).getX())) {
			return box;
		}
		var ship = Constructs.at(seat.level(), seat.getX(), seat.getZ());
		return ship == null ? ((Player) (Object) this).getBoundingBox() : ship.toWorld(box);
	}
}
