package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sky;
import dev.dragonfly.entity.Aboard;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Двор — часть мира, хоть и за его краем. */
@Mixin(Level.class)
abstract class LevelMixin {
	@Inject(method = "isInWorldBoundsHorizontal", at = @At("HEAD"), cancellable = true)
	private static void dragonfly$yardIsInWorld(BlockPos pos, CallbackInfoReturnable<Boolean> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(true);
		}
	}

	@Inject(method = "getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at = @At("HEAD"), cancellable = true)
	private void dragonfly$heightInYard(Heightmap.Types type, int x, int z, CallbackInfoReturnable<Integer> result) {
		if (Yard.contains(x)) {
			Level level = (Level) (Object) this;
			result.setReturnValue(level.hasChunk(x >> 4, z >> 4) ? level.getChunk(x >> 4, z >> 4).getHeight(type, x & 15, z & 15) + 1 : level.getMinY());
		}
	}

	// рядом с конструкцией во дворе пусто, и загружать пустой чанк ради одного взгляда незачем

	@Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
	private void dragonfly$noBlock(BlockPos pos, CallbackInfoReturnable<BlockState> result) {
		if (Yard.contains(pos) && dragonfly$vacant(pos)) {
			result.setReturnValue(Blocks.AIR.defaultBlockState());
		}
	}

	/** Жидкость в клетке конструкции — та, в которой эта клетка на самом деле: море вокруг корабля и натёкшее в трюм блоками двора не стоят. */
	@Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
	private void dragonfly$fluid(BlockPos pos, CallbackInfoReturnable<FluidState> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(Depths.within((Level) (Object) this, pos));
		}
	}

	/** Под крышей корабля дождя нет, а на палубе он тот же, что над этим местом мира. */
	@WrapMethod(method = "precipitationAt")
	private Biome.Precipitation dragonfly$falls(BlockPos pos, Operation<Biome.Precipitation> original) {
		Level level = (Level) (Object) this;
		return Sky.plain(level, pos) ? original.call(pos) : Sky.falls(level, pos);
	}

	@Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
	private void dragonfly$noBlockEntity(BlockPos pos, CallbackInfoReturnable<BlockEntity> result) {
		if (Yard.contains(pos) && dragonfly$vacant(pos)) {
			result.setReturnValue(null);
		}
	}

	/** Сменилось то, что блок хранит: топливо, обороты. От этого может зависеть, что он делает с конструкцией. */
	@Inject(method = "blockEntityChanged", at = @At("HEAD"))
	private void dragonfly$stirred(BlockPos pos, CallbackInfo info) {
		if ((Object) this instanceof ServerLevel || Yard.contains(pos)) {
			Devices.changed((Level) (Object) this, pos);
		}
	}

	@Unique
	private boolean dragonfly$vacant(BlockPos pos) {
		return (Object) this instanceof ServerLevel level && ServerConstructs.vacant(level, pos.getX() >> 4, pos.getZ() >> 4);
	}

	// блоки конструкции ищут существ у себя, во дворе, а те — в мире

	@Inject(method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;", at = @At("RETURN"))
	private void dragonfly$aboard(@Nullable Entity except, AABB box, Predicate<? super Entity> selector, CallbackInfoReturnable<List<Entity>> result) {
		if (Yard.contains(box.minX)) {
			List<Entity> found = result.getReturnValue();
			Aboard.in((Level) (Object) this, box, entity -> {
				if (entity != except && selector.test(entity) && !found.contains(entity)) {
					found.add(entity);
				}
			});
		}
	}

	@Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;Ljava/util/List;I)V", at = @At("RETURN"))
	private <T extends Entity> void dragonfly$aboard(EntityTypeTest<Entity, T> type, AABB box, Predicate<? super T> selector, List<? super T> found, int most, CallbackInfo info) {
		if (Yard.contains(box.minX)) {
			Aboard.in((Level) (Object) this, box, entity -> {
				T one = type.tryCast(entity);
				if (one != null && found.size() < most && selector.test(one) && !found.contains(one)) {
					found.add(one);
				}
			});
		}
	}
}
