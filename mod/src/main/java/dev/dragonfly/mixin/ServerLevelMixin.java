package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sky;
import dev.dragonfly.entity.Crew;
import dev.dragonfly.entity.Visit;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.level.block.state.BlockState;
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

	/** Корабли здесь останутся, а он уходит: чанков, которые к нему ещё не дошли, он ждать не должен, иначе за ними встанет и новый мир. */
	@Inject(method = "removePlayerImmediately", at = @At("HEAD"))
	private void dragonfly$left(ServerPlayer player, Entity.RemovalReason reason, CallbackInfo info) {
		if (reason == Entity.RemovalReason.CHANGED_DIMENSION) {
			dragonfly$constructs().left(player);
		}
	}

	/** Кто бы ни отправил существо во двор — телепорт, команда, мод, — жить оно там не будет. */
	@Inject(method = "tickNonPassenger", at = @At("HEAD"))
	private void dragonfly$strayed(Entity entity, CallbackInfo info) {
		if (Yard.contains(entity.getX())) {
			dragonfly$constructs().walking().release(entity);
		}
	}

	/** Игра записывает кровати и ульи после всех дел, а груз переезжает целиком и сразу: в этот же миг их уже ищут на новом месте. */
	@WrapOperation(method = {"method_66017", "method_66019"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;execute(Ljava/lang/Runnable;)V"))
	private void dragonfly$atOnce(MinecraftServer server, Runnable record, Operation<Void> original) {
		if (server.isSameThread() && dragonfly$constructs().moving) {
			record.run();
		} else {
			original.call(server, record);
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
		return Constructs.place((ServerLevel) (Object) this, pos);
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

	/** За границей мира не тронуть и блоки корабля: она сдвинулась, а он остался снаружи. */
	@ModifyArg(method = "mayInteract", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;isWithinBounds(Lnet/minecraft/core/BlockPos;)Z"))
	private BlockPos dragonfly$beyondBorder(BlockPos pos) {
		return dragonfly$heardAfar(pos);
	}

	// погода

	/** Снег ложится и на палубу, вода в бассейне замерзает, котёл наполняется. А под кораблём снега нет, и море внутри корпуса не встаёт льдом. */
	@Inject(method = "tickPrecipitation", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getBiome(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/Holder;"), cancellable = true)
	private void dragonfly$settles(BlockPos pos, CallbackInfo info, @Local(ordinal = 1) BlockPos top) {
		if (!Sky.settles((ServerLevel) (Object) this, top)) {
			info.cancel();
		}
	}

	/** Холодно ли на высоте, где корабль, а не там, где его блоки. */
	@ModifyArg(method = "tickPrecipitation", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private BlockPos dragonfly$climate(BlockPos pos) {
		return dragonfly$heardAfar(pos);
	}

	@ModifyExpressionValue(method = "findLightningTargetAround", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;getHeightmapPos(Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$mast(BlockPos ground) {
		return dragonfly$constructs().storm.over(ground);
	}

	/** Громоотводы кораблей ищет сама гроза: игра сравнила бы их высоту с высотой столбца мира. */
	@ModifyArg(method = "findLightningRod", index = 1, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager;findClosest(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;"))
	private Predicate<BlockPos> dragonfly$groundRods(Predicate<BlockPos> highest) {
		return pos -> !Yard.contains(pos) && highest.test(pos);
	}

	@ModifyReturnValue(method = "findLightningRod", at = @At("RETURN"))
	private Optional<BlockPos> dragonfly$rod(Optional<BlockPos> rod, BlockPos center) {
		return dragonfly$constructs().storm.rod(rod, center);
	}

	@ModifyArg(method = "tickThunder", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LightningBolt;snapTo(Lnet/minecraft/world/phys/Vec3;)V"))
	private Vec3 dragonfly$strike(Vec3 at, @Local BlockPos cell) {
		return dragonfly$constructs().storm.strike(cell, at);
	}

	@WrapOperation(method = "tickThunder", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/animal/equine/SkeletonHorse;setPos(DDD)V"))
	private void dragonfly$trap(SkeletonHorse horse, double x, double y, double z, Operation<Void> original, @Local BlockPos cell) {
		Vec3 at = dragonfly$constructs().storm.strike(cell, new Vec3(x, y, z));
		original.call(horse, at.x, at.y, at.z);
	}

	@ModifyExpressionValue(method = "tickThunder", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState dragonfly$target(BlockState world, @Local BlockPos cell) {
		return dragonfly$constructs().storm.target(cell, world);
	}
}
