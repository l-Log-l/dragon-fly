package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.dragonfly.construct.Berth;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.entity.Course;
import dev.dragonfly.entity.Recall;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityProcessor;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin implements Berth.Holder {
	@Unique
	private @Nullable Berth dragonfly$berth;

	@Override
	public @Nullable Berth dragonfly$berth() {
		return dragonfly$berth;
	}

	@Override
	public void dragonfly$berth(@Nullable Berth berth) {
		dragonfly$berth = berth;
	}

	@Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
	private void dragonfly$saveBerth(ValueOutput output, CallbackInfo info) {
		output.storeNullable(Berth.KEY, Berth.CODEC, Berth.of((ServerPlayer) (Object) this));
	}

	@Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
	private void dragonfly$loadBerth(ValueInput input, CallbackInfo info) {
		dragonfly$berth = input.read(Berth.KEY, Berth.CODEC).orElse(null);
	}

	/** Лодка, в которой игрок сидел на палубе, появляется там же, на палубе. */
	@ModifyArg(method = "loadAndSpawnParentVehicle", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/EntityType;loadEntityRecursive(Lnet/minecraft/world/level/storage/ValueInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/entity/EntityProcessor;)Lnet/minecraft/world/entity/Entity;"))
	private EntityProcessor dragonfly$vehicle(EntityProcessor add) {
		return entity -> {
			Berth.board((ServerPlayer) (Object) this, entity);
			return add.process(entity);
		};
	}

	@Inject(method = "loadAndSpawnParentVehicle", at = @At("RETURN"))
	private void dragonfly$boarded(ValueInput input, CallbackInfo info) {
		dragonfly$berth = null;
	}

	@Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("HEAD"))
	private void dragonfly$findBed(boolean use, TeleportTransition.PostTeleportTransition after, CallbackInfoReturnable<TeleportTransition> result) {
		Recall.home((ServerPlayer) (Object) this);
	}

	/** Кровать во дворе, а возрождается игрок там, где корабль. */
	@ModifyReturnValue(method = "findRespawnPositionAndUseSpawnBlock", at = @At("RETURN"))
	private TeleportTransition dragonfly$aboard(TeleportTransition place) {
		if (!Yard.contains(place.position().x)) {
			return place;
		}
		TeleportTransition home = ServerConstructs.of(place.newLevel()).home((ServerPlayer) (Object) this, place);
		return home != null ? home : TeleportTransition.missingRespawnBlock((ServerPlayer) (Object) this, place.postTeleportTransition());
	}

	/** Погибший на палубе оставил вещи на ней: компас возвращения ведёт туда, куда она уплыла. */
	@ModifyArg(method = "die", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/GlobalPos;of(Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/GlobalPos;"))
	private BlockPos dragonfly$diedAboard(BlockPos pos) {
		return Course.place((ServerPlayer) (Object) this);
	}
}
