package dev.dragonfly.create.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.zurrtum.create.content.contraptions.mounted.CartAssemblerBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.api.Construct;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/** Сборщик грузит постройку на вагонетку. */
@Mixin(value = CartAssemblerBlockEntity.class, remap = false)
abstract class CartAssemblerBlockEntityMixin extends SmartBlockEntity {
	/** Дальше второй вагонетки той же постройки не бывает. */
	private static final double PAIR = 16;

	private CartAssemblerBlockEntityMixin(BlockEntityType<?> type, BlockPos pos, BlockState state) {
		super(type, pos, state);
	}

	@WrapMethod(method = "tryAssemble")
	private void dragonfly$among(AbstractMinecart cart, Operation<Void> original) {
		if (cart != null) {
			Construct.among(level, new AABB(worldPosition).inflate(PAIR), () -> original.call(cart));
		}
	}
}
