package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.lithium.Sleepers;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lithium помнит, что вокруг воронки, и ни сундука у причала, ни вещи на палубе в его памяти нет. Поэтому сначала ходит он, а если ему
 * нечего взять и некуда положить, рядом с кораблём ищет сама игра.
 */
@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin implements Sleepers.Waiting {
	@Shadow
	private Direction facing;

	@Shadow
	private static @Nullable Container getBlockContainer(Level level, BlockPos pos, BlockState state) {
		throw new AssertionError();
	}

	@Shadow
	private static int[] getSlots(Container container, Direction side) {
		throw new AssertionError();
	}

	@Shadow
	private static boolean tryTakeInItemFromSlot(Hopper hopper, Container container, int slot, Direction side) {
		throw new AssertionError();
	}

	@Shadow
	private boolean inventoryFull() {
		throw new AssertionError();
	}

	@Unique
	private static boolean dragonfly$near(Level level, BlockPos pos) {
		return Yard.contains(pos) || Constructs.of(level).touches(new AABB(pos).inflate(1));
	}

	/** Свой ли сундук в этой клетке: о нём Lithium знает. */
	@Unique
	private static boolean dragonfly$own(Level level, BlockPos pos) {
		return getBlockContainer(level, pos, level.getBlockState(pos)) != null;
	}

	@WrapMethod(method = "ejectItems")
	private static boolean dragonfly$eject(Level level, BlockPos pos, HopperBlockEntity self, Operation<Boolean> original) {
		if (original.call(level, pos, self)) {
			return true;
		}
		Direction way = ((HopperBlockEntityMixin) (Object) self).facing;
		BlockPos ahead = pos.relative(way);
		Container there = dragonfly$near(level, pos) && !dragonfly$own(level, ahead) ? HopperBlockEntity.getContainerAt(level, ahead) : null;
		for (int slot = 0; there != null && slot < self.getContainerSize(); slot++) {
			ItemStack stack = self.getItem(slot);
			int count = stack.getCount();
			if (count == 0) {
				continue;
			}
			if (HopperBlockEntity.addItem(self, there, self.removeItem(slot, 1), way.getOpposite()).isEmpty()) {
				there.setChanged();
				return true;
			}
			stack.setCount(count);
			if (count == 1) {
				self.setItem(slot, stack);
			}
		}
		return false;
	}

	@WrapMethod(method = "suckInItems")
	private static boolean dragonfly$take(Level level, Hopper hopper, Operation<Boolean> original) {
		if (original.call(level, hopper)) {
			return true;
		}
		// вагонетку Lithium не трогает
		if (!(hopper instanceof HopperBlockEntity self) || !dragonfly$near(level, self.getBlockPos())) {
			return false;
		}
		BlockPos above = self.getBlockPos().above();
		if (dragonfly$own(level, above)) {
			return false;
		}
		Container there = HopperBlockEntity.getContainerAt(level, above);
		if (there != null) {
			for (int slot : getSlots(there, Direction.DOWN)) {
				if (tryTakeInItemFromSlot(hopper, there, slot, Direction.DOWN)) {
					return true;
				}
			}
			return false;
		}
		BlockState lid = level.getBlockState(above);
		if (Yard.contains(above) && (!lid.isCollisionShapeFullBlock(level, above) || lid.is(BlockTags.DOES_NOT_BLOCK_HOPPERS))) {
			for (ItemEntity item : HopperBlockEntity.getItemsAtAndAbove(level, hopper)) {
				if (HopperBlockEntity.addItem(hopper, item)) {
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean dragonfly$waits() {
		HopperBlockEntity self = (HopperBlockEntity) (Object) this;
		Level level = self.getLevel();
		BlockPos pos = self.getBlockPos();
		return level != null && (!inventoryFull() && !dragonfly$own(level, pos.above()) || !self.isEmpty() && !dragonfly$own(level, pos.relative(facing)));
	}

	/** Рядом с кораблём та, что ждёт кого-то со стороны, не засыпает. */
	@Inject(method = "checkSleepingConditions()V", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
	private void dragonfly$wakeful(CallbackInfo info) {
		HopperBlockEntity self = (HopperBlockEntity) (Object) this;
		if (self.getLevel() != null && dragonfly$near(self.getLevel(), self.getBlockPos()) && dragonfly$waits()) {
			info.cancel();
		}
	}
}
