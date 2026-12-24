package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.client.Mote;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.entity.Figure;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Particle.class)
abstract class ParticleMixin implements Mote {
	/** Насколько ниже частицы ищется блок, который её родил: искры и брызги начинаются над ним. */
	@Unique
	private static final int dragonfly$DEPTH = 2;

	@Shadow
	@Final
	protected ClientLevel level;
	@Shadow
	protected double xo;
	@Shadow
	protected double yo;
	@Shadow
	protected double zo;
	@Shadow
	protected double x;
	@Shadow
	protected double y;
	@Shadow
	protected double z;
	@Shadow
	protected double xd;
	@Shadow
	protected double yd;
	@Shadow
	protected double zd;
	@Shadow
	protected float gravity;

	/** Где она во дворе, пока её показывают в мире. */
	@Unique
	private @Nullable Vec3 dragonfly$home;
	@Unique
	private @Nullable Vec3 dragonfly$old;

	@Shadow
	public abstract void setPos(double x, double y, double z);

	@Shadow
	public abstract void remove();

	@Unique
	private void dragonfly$put(Vec3 at, Vec3 way) {
		setPos(at.x, at.y, at.z);
		xo = at.x;
		yo = at.y;
		zo = at.z;
		xd = way.x;
		yd = way.y;
		zd = way.z;
	}

	@Override
	public void dragonfly$board() {
		Construct construct = Yard.contains(x) ? null : dragonfly$deck();
		if (construct != null) {
			dragonfly$put(construct.toYard(x, y, z), construct.frame().turnIn(new Vec3(xd, yd, zd)));
		}
	}

	/** Конструкция, блок которой ближе всего под частицей. Если ближе блок мира, она — его. */
	@Unique
	private @Nullable Construct dragonfly$deck() {
		Constructs<?> constructs = Constructs.of(level);
		if (constructs.isEmpty()) {
			return null;
		}
		List<? extends Construct> near = constructs.near(new AABB(x - 1, y - dragonfly$DEPTH - 1, z - 1, x + 1, y + 1, z + 1));
		for (int down = 0; down <= dragonfly$DEPTH && !near.isEmpty(); down++) {
			BlockState world = level.getBlockState(BlockPos.containing(x, y - down, z));
			if (!world.isAir() && !(world.liquid() && Depths.hull(level, x, y - down, z) != null)) {
				return null;
			}
			for (Construct construct : near) {
				if (!level.getBlockState(BlockPos.containing(construct.toYard(x, y - down, z))).isAir()) {
					return construct;
				}
			}
		}
		return null;
	}

	@Override
	public void dragonfly$leave() {
		if (!Yard.contains(x)) {
			return;
		}
		Construct construct = Constructs.at(level, x, z);
		if (construct == null) {
			remove();
			return;
		}
		Vec3 local = new Vec3(x - construct.zero.getX(), y - construct.zero.getY(), z - construct.zero.getZ());
		if (!construct.box().inflate(1).contains(local)) {
			Vec3 at = construct.before().out(local.x, local.y, local.z);
			dragonfly$put(at, construct.frame().turnOut(new Vec3(xd, yd, zd)).add(construct.speed(construct.ridden(at))));
		}
	}

	@Override
	public void dragonfly$settle() {
		if (Yard.contains(x) != Yard.contains(xo)) {
			xo = x;
			yo = y;
			zo = z;
		}
	}

	@Override
	public void dragonfly$pull(double pull) {
		Construct construct = pull == 0 ? null : Constructs.at(level, x, z);
		if (construct != null) {
			Vec3 down = construct.frame().turnIn(new Vec3(0, -pull, 0));
			xd += down.x;
			yd += down.y + pull;
			zd += down.z;
		}
	}

	/** На наклонной палубе вес тянет не вдоль её осей. */
	@Inject(method = "tick", at = @At(value = "FIELD", target = "Lnet/minecraft/client/particle/Particle;yd:D", opcode = Opcodes.PUTFIELD, ordinal = 0, shift = At.Shift.AFTER))
	private void dragonfly$fall(CallbackInfo info) {
		dragonfly$pull(0.04 * gravity);
	}

	/** Легла ли она: на опрокинутом корабле пол — это его потолок или стена. */
	@WrapOperation(method = "move", at = @At(value = "FIELD", target = "Lnet/minecraft/client/particle/Particle;onGround:Z", opcode = Opcodes.PUTFIELD))
	private void dragonfly$lie(Particle self, boolean lies, Operation<Void> original,
			@Local(ordinal = 0, argsOnly = true) double wentX, @Local(ordinal = 1, argsOnly = true) double wentY, @Local(ordinal = 2, argsOnly = true) double wentZ,
			@Local(ordinal = 3) double wayX, @Local(ordinal = 4) double wayY, @Local(ordinal = 5) double wayZ) {
		Construct construct = Constructs.at(level, x, z);
		Direction down = construct == null ? Direction.DOWN : Figure.up(construct).getOpposite();
		if (down != Direction.DOWN) {
			Direction.Axis axis = down.getAxis();
			double way = axis.choose(wayX, wayY, wayZ);
			lies = way != axis.choose(wentX, wentY, wentZ) && way * down.getAxisDirection().getStep() > 0;
		}
		original.call(self, lies);
	}

	// кадр

	@Override
	public boolean dragonfly$show(float part) {
		Construct construct = Yard.contains(x) ? Constructs.at(level, x, z) : null;
		if (construct == null) {
			return false;
		}
		dragonfly$home = new Vec3(x, y, z);
		dragonfly$old = new Vec3(xo, yo, zo);
		Vec3 at = construct.toWorld(Mth.lerp(part, xo, x), Mth.lerp(part, yo, y), Mth.lerp(part, zo, z));
		x = xo = at.x;
		y = yo = at.y;
		z = zo = at.z;
		return true;
	}

	@Override
	public void dragonfly$hide() {
		x = dragonfly$home.x;
		y = dragonfly$home.y;
		z = dragonfly$home.z;
		xo = dragonfly$old.x;
		yo = dragonfly$old.y;
		zo = dragonfly$old.z;
		dragonfly$home = dragonfly$old = null;
	}

	@ModifyExpressionValue(method = "getLightColor", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;containing(DDD)Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$light(BlockPos pos) {
		return dragonfly$home == null ? pos : BlockPos.containing(dragonfly$home);
	}
}
