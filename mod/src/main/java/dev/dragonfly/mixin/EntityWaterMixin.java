package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.Sky;
import dev.dragonfly.entity.Ride;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Вода вокруг существа. В трюме моря нет, хотя для мира там его блоки, а в затопленном отсеке и в бассейне на палубе вода есть, хотя
 * для мира там воздух. Кто плывёт, кто тонет и кого жжёт лава, дальше решает сама игра.
 */
@Mixin(Entity.class)
abstract class EntityWaterMixin {
	@Shadow
	private Level level;

	@Shadow
	public abstract double getX();

	@Shadow
	public abstract double getY();

	@Shadow
	public abstract double getZ();

	@Shadow
	public abstract double getEyeY();

	@Shadow
	public abstract double getFluidHeight(TagKey<Fluid> type);

	@Shadow
	public abstract AABB getBoundingBox();

	@Inject(method = "updateInWaterStateAndDoFluidPushing", at = @At("HEAD"))
	private void dragonfly$dry(CallbackInfoReturnable<Boolean> result) {
		Ride.dry((Entity) (Object) this);
	}

	@ModifyExpressionValue(method = "updateFluidHeightAndDoFluidPushing", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$around(FluidState world, TagKey<Fluid> type, double push, @Local BlockPos.MutableBlockPos pos, @Local AABB box) {
		FluidState here = Depths.around(level, pos, box, world);
		if (here != world && here.is(type)) {
			Ride.bathe((Entity) (Object) this, here);
		}
		return here;
	}

	@ModifyExpressionValue(method = "updateFluidOnEyes", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$atEyes(FluidState world, @Local BlockPos pos) {
		return Depths.at(level, pos, getX(), getEyeY(), getZ(), world);
	}

	@ModifyExpressionValue(method = "updateSwimming", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$atFeet(FluidState world) {
		return Depths.at(level, BlockPos.containing(getX(), getY(), getZ()), getX(), getY(), getZ(), world);
	}

	/** В каюте не мочит и у самого борта: спрашивают о самом существе, а не о клетке мира, в которую оно попало. */
	@WrapOperation(method = "isInRain", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;isRainingAt(Lnet/minecraft/core/BlockPos;)Z"))
	private boolean dragonfly$rained(Level level, BlockPos pos, Operation<Boolean> original) {
		if (Sky.plain(level, pos)) {
			return original.call(level, pos);
		}
		double top = getBoundingBox().maxY;
		return Sky.falls(level, getX(), pos.getY() > getY() ? top : getY(), getZ()) == Biome.Precipitation.RAIN;
	}

	/** Море, лава и водоросли мира не действуют на того, кто внутри корабля, хотя их блоки и стоят на том же месте. */
	@WrapOperation(method = "checkInsideBlocks(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/InsideBlockEffectApplier$StepBasedCollector;Lit/unimi/dsi/fastutil/longs/LongSet;I)I",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;forEachBlockIntersectedBetween(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/BlockGetter$BlockStepVisitor;)Z"))
	private boolean dragonfly$inHold(Vec3 from, Vec3 to, AABB end, BlockGetter.BlockStepVisitor visitor, Operation<Boolean> original) {
		AABB way = end.expandTowards(from.subtract(to));
		if (!Constructs.of(level).touches(way)) {
			return original.call(from, to, end, visitor);
		}
		BlockGetter.BlockStepVisitor real = (pos, step) -> {
			FluidState world = level.getFluidState(pos);
			return !world.isEmpty() && Depths.around(level, pos, way, world) != world || visitor.visit(pos, step);
		};
		return original.call(from, to, end, real);
	}

	/** Вода мира не замедлит того, кто идёт по дну сухого трюма. */
	@ModifyExpressionValue(method = "getBlockSpeedFactor", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$inside(BlockState world) {
		return Depths.block(level, getX(), getY(), getZ(), world);
	}

	/** Брызги летят от поверхности, а в отсеке она где угодно, а не у верха клетки. */
	@ModifyArg(method = "doWaterSplashEffect", index = 2, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
	private double dragonfly$splash(double y) {
		return Ride.bathes((Entity) (Object) this) ? getY() + getFluidHeight(FluidTags.WATER) + 1 / 9.0 : y;
	}
}
