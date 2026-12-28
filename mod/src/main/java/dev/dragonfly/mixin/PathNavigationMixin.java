package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Shore;
import dev.dragonfly.entity.Course;
import dev.dragonfly.yard.Yard;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.FlyingPathNavigation;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Путь по палубе и мимо кораблей. */
@Mixin(PathNavigation.class)
abstract class PathNavigationMixin {
	@Shadow
	@Final
	protected Mob mob;
	@Shadow
	@Final
	protected Level level;
	@Shadow
	protected @Nullable Path path;

	@WrapMethod(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;")
	private @Nullable Path dragonfly$onDeck(Set<BlockPos> targets, int margin, boolean above, int reach, float length, Operation<Path> original) {
		return Course.among(mob, () -> original.call(targets, margin, above, reach, length));
	}

	@WrapOperation(
		method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "NEW", target = "(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/PathNavigationRegion;")
	)
	private PathNavigationRegion dragonfly$around(Level level, BlockPos low, BlockPos high, Operation<PathNavigationRegion> original, @Local(argsOnly = true) Set<BlockPos> targets) {
		Construct deck = Course.here(mob);
		boolean aboard = deck != null && !((Object) this instanceof FlyingPathNavigation) && targets.stream().allMatch(target -> Constructs.at(level, target) == deck);
		Shore shore = Shore.open(level, deck, aboard, low, high);
		return shore == null ? original.call(level, low, high) : shore;
	}

	@WrapOperation(
		method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/PathFinder;findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;")
	)
	private @Nullable Path dragonfly$find(PathFinder finder, PathNavigationRegion region, Mob mob, Set<BlockPos> targets, float length, int reach, float effort, Operation<Path> original) {
		try (Shore shore = region instanceof Shore near ? near : null) {
			return Course.find(mob, targets, cells -> original.call(finder, region, mob, cells, length, reach, effort));
		}
	}

	/** В начале пути игра снимает с него узлы, на которых моб уже стоит или где его сожжёт солнце, и запоминает, откуда он вышел. */
	@WrapMethod(method = "moveTo(Lnet/minecraft/world/level/pathfinder/Path;D)Z")
	private boolean dragonfly$start(@Nullable Path path, double speed, Operation<Boolean> original) {
		BlockPos next = path == null || path.isDone() ? null : path.getNextNodePos();
		if (next == null || !Yard.contains(next)) {
			return original.call(path, speed);
		}
		Construct deck = Constructs.at(level, next);
		return deck == null ? original.call(null, speed) : Course.among(mob, deck, () -> original.call(path, speed));
	}

	/** Блок сменился: не на пути ли он? Путь во дворе, а моб в мире. */
	@ModifyExpressionValue(method = "shouldRecomputePath", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$middle(Vec3 middle) {
		Construct deck = Constructs.at(level, path.getEndNode().asBlockPos());
		Vec3 at = mob.position();
		return deck == null || Yard.contains(at.x) ? middle : middle.add(deck.toYard(at).subtract(at).scale(0.5));
	}

	/** Палуба соседнего корабля не на той же высоте, что клетки своего. */
	@ModifyReturnValue(method = "getGroundY", at = @At("RETURN"))
	private double dragonfly$ground(double plain, Vec3 to) {
		return Shore.floor(level, to, plain);
	}

	/** Тот, к кому идут, стоит на палубе: путь ведёт в её клетку, и пока он не сошёл с места, прокладывать его заново незачем, хоть корабль и летит. */
	@WrapOperation(
		method = "createPath(Lnet/minecraft/world/entity/Entity;I)Lnet/minecraft/world/level/pathfinder/Path;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;blockPosition()Lnet/minecraft/core/BlockPos;")
	)
	private BlockPos dragonfly$target(Entity target, Operation<BlockPos> original) {
		return Course.place(target);
	}
}
