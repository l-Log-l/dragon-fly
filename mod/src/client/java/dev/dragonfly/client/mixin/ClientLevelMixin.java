package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.Ambience;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.yard.Yard;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin implements Constructs.Holder {
	@Unique
	private ClientConstructs dragonfly$constructs;

	@Override
	public ClientConstructs dragonfly$constructs() {
		if (dragonfly$constructs == null) {
			dragonfly$constructs = new ClientConstructs((ClientLevel) (Object) this);
		}
		return dragonfly$constructs;
	}

	/** Трава на корабле того же цвета, что и под ним, а не там, где его блоки. Спрашивают об этом и фоновые потоки. */
	@Inject(method = "getBlockTint", at = @At("HEAD"), cancellable = true)
	private void dragonfly$tint(BlockPos pos, ColorResolver kind, CallbackInfoReturnable<Integer> result) {
		ClientConstruct construct = Yard.contains(pos) ? dragonfly$constructs().at(pos.getX(), pos.getZ()) : null;
		if (construct != null) {
			result.setReturnValue(construct.tint.color(pos, kind));
		}
	}

	@Shadow
	private @Nullable Block getMarkerParticleTarget() {
		throw new AssertionError();
	}

	/** Далеко ли звук и частица от глаза: место у них во дворе, а глаз в мире. */
	@WrapOperation(method = {"doAddParticle", "playSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZJ)V"},
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
	private double dragonfly$far(Vec3 eye, double x, double y, double z, Operation<Double> original) {
		if (!Yard.contains(x)) {
			return original.call(eye, x, y, z);
		}
		Vec3 at = Constructs.toWorld((ClientLevel) (Object) this, x, y, z);
		return original.call(eye, at.x, at.y, at.z);
	}

	/** Взвесь и капли бывают только там, где вода есть на самом деле: не в трюме от моря вокруг, зато в залитом отсеке. */
	@ModifyExpressionValue(method = "doAnimateTick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState dragonfly$murk(FluidState fluid, @Local(argsOnly = true) BlockPos.MutableBlockPos pos) {
		ClientLevel level = (ClientLevel) (Object) this;
		return fluid.isEmpty() || Yard.contains(pos) || Depths.hull(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) == null ? fluid : Fluids.EMPTY.defaultFluidState();
	}

	/** Капли собираются под блоком, а у опрокинутого корабля «под» — не там, где у его двора. */
	@WrapOperation(method = "doAnimateTick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;trySpawnDripParticles(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/particles/ParticleOptions;Z)V"))
	private void dragonfly$drip(ClientLevel level, BlockPos below, BlockState state, ParticleOptions drop, boolean tight, Operation<Void> original,
			@Local(argsOnly = true) BlockPos.MutableBlockPos wet) {
		Direction down = Constructs.down(level, wet);
		if (down == Direction.DOWN) {
			original.call(level, below, state, drop, tight);
		} else {
			Ambience.drip(level, wet, down, drop);
		}
	}

	@Inject(method = "animateTick", at = @At("RETURN"))
	private void dragonfly$animate(int x, int y, int z, CallbackInfo info) {
		if (!dragonfly$constructs().isEmpty()) {
			Ambience.tick((ClientLevel) (Object) this, x, y, z, getMarkerParticleTarget());
		}
	}
}
