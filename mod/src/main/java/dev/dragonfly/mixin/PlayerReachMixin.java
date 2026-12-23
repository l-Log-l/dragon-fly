package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Walking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Дотянется ли игрок. Спрашивают об этом все: сервер, сундуки, верстаки, экраны модов. */
@Mixin(Player.class)
abstract class PlayerReachMixin {
	/** На сколько тиков игрок видит прошлое сверх задержки связи, и сколько ему прощается всего. */
	@Unique
	private static final double dragonfly$LATE = 3, dragonfly$MOST = 20;

	@Shadow
	public abstract double blockInteractionRange();

	@Shadow
	public abstract double entityInteractionRange();

	@ModifyReturnValue(method = "isWithinBlockInteractionRange", at = @At("RETURN"))
	private boolean dragonfly$blockInYard(boolean reaches, BlockPos pos, double buffer) {
		return reaches || dragonfly$reaches(new AABB(pos), blockInteractionRange() + buffer);
	}

	@ModifyReturnValue(method = "isWithinEntityInteractionRange(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("RETURN"))
	private boolean dragonfly$entityInYard(boolean reaches, AABB box, double buffer) {
		return reaches || dragonfly$reaches(box, entityInteractionRange() + buffer);
	}

	/** Копьё достаёт дальше руки, но меряется так же: до ближайшей точки цели. */
	@WrapOperation(method = "isWithinAttackRange", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/component/AttackRange;isInRange(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/phys/AABB;D)Z"))
	private boolean dragonfly$attackInYard(AttackRange range, LivingEntity self, AABB box, double buffer, Operation<Boolean> original) {
		Construct construct = Constructs.at(self.level(), box.minX, box.minZ);
		if (construct == null) {
			return original.call(range, self, box, buffer);
		}
		Vec3 eye = construct.toYard(self.getEyePosition());
		Vec3 near = construct.toWorld(Math.clamp(eye.x, box.minX, box.maxX), Math.clamp(eye.y, box.minY, box.maxY), Math.clamp(eye.z, box.minZ, box.maxZ));
		return original.call(range, self, new AABB(near, near), buffer + dragonfly$late(construct, near));
	}

	/**
	 * То, до чего игрок тянется, движется не вместе с ним: корабль мимо него или берег мимо корабля. Пока его просьба дошла до сервера,
	 * они разошлись — на столько ему и прощается.
	 */
	@Unique
	private boolean dragonfly$reaches(AABB box, double range) {
		Player player = (Player) (Object) this;
		Constructs<?> constructs = Constructs.of(player.level());
		if (constructs.isEmpty()) {
			return false;
		}
		Construct construct = Constructs.at(player.level(), box.minX, box.minZ);
		Vec3 eye = player.getEyePosition();
		Construct visited = Constructs.at(player.level(), eye.x, eye.z);
		if (visited != construct) {
			eye = visited == null ? eye : visited.toWorld(eye);
			eye = construct == null ? eye : construct.toYard(eye);
		}
		double late = dragonfly$late(construct, construct == null ? box.getCenter() : construct.toWorld(box.getCenter()));
		return box.distanceToSqr(eye) < (range + late) * (range + late);
	}

	/** На сколько игрок и то, что стоит в этой точке мира, разошлись, пока шла просьба. */
	@Unique
	private double dragonfly$late(@Nullable Construct construct, Vec3 at) {
		if (!((Object) this instanceof ServerPlayer player)) {
			return 0;
		}
		Vec3 theirs = construct == null ? Vec3.ZERO : construct.speed(at);
		return Walking.drift(player).distanceTo(theirs) * Math.min(player.connection.latency() / 50.0 + dragonfly$LATE, dragonfly$MOST);
	}
}
