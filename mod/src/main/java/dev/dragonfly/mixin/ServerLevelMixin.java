package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Crew;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerLevel.class)
abstract class ServerLevelMixin implements Constructs.Holder {
	/** Дальше этого трещин на блоке не видно, квадрат расстояния. */
	@Unique
	private static final double dragonfly$CRACKS = 32 * 32;

	@Shadow
	public abstract List<ServerPlayer> players();

	@Unique
	private ServerConstructs dragonfly$constructs;

	@Override
	public ServerConstructs dragonfly$constructs() {
		if (dragonfly$constructs == null) {
			dragonfly$constructs = new ServerConstructs((ServerLevel) (Object) this);
		}
		return dragonfly$constructs;
	}

	/** Рождённое у блоков двора выходит в мир, а брошенное с корабля летит вместе с кораблём. */
	@Inject(method = "addEntity", at = @At("HEAD"))
	private void dragonfly$born(Entity entity, CallbackInfoReturnable<Boolean> result) {
		dragonfly$constructs().walking().release(entity);
		dragonfly$constructs().walking().born(entity);
	}

	/** Кто бы ни отправил существо во двор — телепорт, команда, мод, — жить оно там не будет. */
	@Inject(method = "tickNonPassenger", at = @At("HEAD"))
	private void dragonfly$strayed(Entity entity, CallbackInfo info) {
		if (Yard.contains(entity.getX())) {
			dragonfly$constructs().walking().release(entity);
		}
	}

	/** Корабль живёт целиком: и тот, кто стоит на носу, над уже замершим миром. */
	@WrapOperation(method = "method_31420", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/DistanceManager;inEntityTickingRange(J)Z"))
	private boolean dragonfly$sails(DistanceManager distances, long chunk, Operation<Boolean> original, @Local(argsOnly = true) Entity entity) {
		return original.call(distances, chunk) || Crew.sails(entity);
	}

	// кто рядом с блоком двора

	@WrapMethod(method = "sendParticles(Lnet/minecraft/server/level/ServerPlayer;ZDDDLnet/minecraft/network/protocol/Packet;)Z")
	private boolean dragonfly$particles(ServerPlayer player, boolean far, double x, double y, double z, Packet<?> packet, Operation<Boolean> original) {
		ServerLevel level = (ServerLevel) (Object) this;
		Vec3 at = Constructs.toWorld(level, new Vec3(x, y, z));
		boolean[] sent = new boolean[1];
		Visit.outside(level, () -> sent[0] = original.call(player, far, at.x, at.y, at.z, packet));
		return sent[0];
	}

	@Inject(method = "destroyBlockProgress", at = @At("HEAD"), cancellable = true)
	private void dragonfly$cracks(int who, BlockPos pos, int progress, CallbackInfo info) {
		if (Yard.contains(pos)) {
			Vec3 at = Constructs.toWorld((ServerLevel) (Object) this, Vec3.atCenterOf(pos));
			for (ServerPlayer player : players()) {
				if (player.getId() != who && player.distanceToSqr(at) < dragonfly$CRACKS) {
					player.connection.send(new ClientboundBlockDestructionPacket(who, pos, progress));
				}
			}
			info.cancel();
		}
	}

	@ModifyVariable(method = "globalLevelEvent", at = @At("HEAD"), argsOnly = true)
	private BlockPos dragonfly$heardAfar(BlockPos pos) {
		return Yard.contains(pos) ? BlockPos.containing(Constructs.toWorld((ServerLevel) (Object) this, Vec3.atCenterOf(pos))) : pos;
	}

	/** Кровать в Незере взорвалась на корабле — взрыв там, где корабль. */
	@ModifyExpressionValue(method = "explode", at = @At(value = "NEW", target = "(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 dragonfly$blast(Vec3 center) {
		return Constructs.toWorld((ServerLevel) (Object) this, center);
	}

	/** Защита места возрождения действует и на корабль, который над ним завис. */
	@ModifyArg(method = "mayInteract", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;isUnderSpawnProtection(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/player/Player;)Z"))
	private BlockPos dragonfly$protectedSpawn(BlockPos pos) {
		return dragonfly$heardAfar(pos);
	}
}
