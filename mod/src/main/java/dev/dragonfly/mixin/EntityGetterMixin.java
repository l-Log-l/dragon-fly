package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Overlap;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.entity.Hard;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.entity.Walking;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Не занято ли место, куда ставят блок, и обо что здесь можно стукнуться. */
@Mixin(EntityGetter.class)
interface EntityGetterMixin {
	@WrapOperation(method = "getEntityCollisions", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/EntityGetter;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
	private List<Entity> dragonfly$hard(EntityGetter self, @Nullable Entity source, AABB box, Predicate<? super Entity> stops, Operation<List<Entity>> original) {
		List<Entity> hard = self instanceof Level level ? Hard.near(level, source, box, stops) : null;
		return hard == null ? original.call(self, source, box, stops) : hard;
	}

	/** Блок ставят на конструкцию, а существо стоит в мире: мешает ли оно, видно среди её блоков. */
	@WrapOperation(method = "isUnobstructed", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getBoundingBox()Lnet/minecraft/world/phys/AABB;"))
	private AABB dragonfly$beside(Entity entity, Operation<AABB> original, @Local(argsOnly = true) VoxelShape block) {
		Construct construct = this instanceof Level level ? Constructs.at(level, block.min(Direction.Axis.X), block.min(Direction.Axis.Z)) : null;
		return construct == null ? Visit.box(entity) : Figure.of(construct, entity);
	}

	/** Блок мира не поставить внутрь конструкции, а блок конструкции — внутрь горы. */
	@ModifyReturnValue(method = "isUnobstructed", at = @At("RETURN"))
	private boolean dragonfly$apart(boolean free, @Nullable Entity source, VoxelShape shape) {
		if (!free || shape.isEmpty() || !(this instanceof Level level) || Constructs.of(level).isEmpty()) {
			return free;
		}
		Construct construct = Constructs.at(level, shape.min(Direction.Axis.X), shape.min(Direction.Axis.Z));
		Walking walking = Constructs.of(level).walking();
		for (AABB part : shape.toAabbs()) {
			// стоящие вплотную друг друга чуть задевают
			AABB core = part.deflate(Math.min(1 / 16.0, part.getSize() / 4));
			if (construct == null) {
				if (walking != null && !Yard.contains(core.minX) && !walking.fits(core)) {
					return false;
				}
				continue;
			}
			AABB local = core.move(construct.zero.multiply(-1));
			for (VoxelShape block : level.getBlockCollisions(null, construct.toWorld(core))) {
				for (AABB box : block.toAabbs()) {
					if (Overlap.touches(construct.frame(), box, local)) {
						return false;
					}
				}
			}
		}
		return true;
	}
}
