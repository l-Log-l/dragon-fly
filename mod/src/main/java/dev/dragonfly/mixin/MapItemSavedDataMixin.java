package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.entity.Stance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MapItemSavedData.class)
abstract class MapItemSavedDataMixin {
	/** Карта в рамке на корабле показывает, где сейчас корабль. */
	@WrapOperation(method = "tickCarriedBy", at = @At(value = "INVOKE", ordinal = 1,
			target = "Lnet/minecraft/world/level/saveddata/maps/MapItemSavedData;addDecoration(Lnet/minecraft/core/Holder;Lnet/minecraft/world/level/LevelAccessor;Ljava/lang/String;DDDLnet/minecraft/network/chat/Component;)V"))
	private void dragonfly$whereTheShipIs(MapItemSavedData self, Holder<MapDecorationType> type, @Nullable LevelAccessor level, String key, double x, double z, double turn, @Nullable Component name,
			Operation<Void> original, @Local ItemFrame frame, @Local BlockPos pos) {
		Construct construct = Constructs.at(frame.level(), pos);
		if (construct == null) {
			original.call(self, type, level, key, x, z, turn, name);
			return;
		}
		Vec3 at = construct.toWorld(Vec3.atCenterOf(pos)), way = construct.frame().turnOut(Vec3.atLowerCornerOf(frame.getDirection().getUnitVec3i()));
		original.call(self, type, level, key, at.x, at.z, (double) Stance.yaw(way, 0), name);
	}
}
