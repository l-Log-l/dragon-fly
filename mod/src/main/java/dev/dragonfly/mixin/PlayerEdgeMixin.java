package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Visit;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Крадущийся не шагнёт за край палубы, как бы она ни повернулась. */
@Mixin(Player.class)
abstract class PlayerEdgeMixin extends LivingEntity {
	private PlayerEdgeMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	@Shadow
	protected abstract boolean isStayingOnGroundSurface();

	/** Край меряется среди блоков палубы, и вдоль него же можно идти дальше. */
	@WrapMethod(method = "maybeBackOffFromEdge")
	private Vec3 dragonfly$alongEdge(Vec3 motion, MoverType mover, Operation<Vec3> original) {
		Construct deck = motion.y <= 0 && isStayingOnGroundSurface() ? Course.deck(this) : null;
		if (deck == null || Course.here(this) != null) {
			return original.call(motion, mover);
		}
		Vec3 way = deck.frame().turnIn(motion);
		Vec3 along = new Vec3(way.x, 0, way.z);
		Vec3 safe = Course.among(this, deck, () -> original.call(along, mover));
		return safe.x == along.x && safe.z == along.z ? motion : motion.add(deck.frame().turnOut(safe.subtract(along)));
	}

	@ModifyReturnValue(method = "canFallAtLeast", at = @At("RETURN"))
	private boolean dragonfly$overboard(boolean falls, double x, double z, double height) {
		Visit visit = falls ? Visit.of(this) : null;
		if (visit == null) {
			return falls;
		}
		AABB box = getBoundingBox();
		return Constructs.of(level()).walking().overboard(this, visit.construct(), new AABB(box.minX + x, box.minY - height, box.minZ + z, box.maxX + x, box.minY, box.maxZ + z));
	}
}
