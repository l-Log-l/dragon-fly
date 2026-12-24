package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Натёкшее в трюм вычерпывают теми же вёдрами и губками, что и озеро. Блоков у такой воды нет, поэтому там, где игра ищет блок, ей
 * подставляют источник, а берут и наливают — прямо в отсек.
 */
public final class Bilge {
	/** Столько вбирает губка у самой игры, блоков. */
	private static final int SPONGE = 64;

	private Bilge() {
	}

	/** Блок в клетке двора для того, кто тянется к нему ведром: из-под воды отсека — источник. */
	public static BlockState seen(Level level, BlockPos yard, BlockState own) {
		Rooms.Fill fill = own.getFluidState().isEmpty() ? Depths.reach(level, yard) : null;
		return fill == null ? own : fill.fluid().defaultFluidState().createLegacyBlock();
	}

	/** Достаёт ли до этой клетки двора жидкость отсека. */
	public static boolean holds(Level level, BlockPos yard) {
		return Depths.own(level, yard).isEmpty() && Depths.reach(level, yard) != null;
	}

	/**
	 * Полное ведро из отсека. Воду можно вычерпать до дна: последним ведром — и меньше блока. А лаву, которой не набралось на ведро, так
	 * можно было бы размножить.
	 */
	public static ItemStack scoop(Level level, BlockPos yard) {
		Rooms.Fill fill = Depths.reach(level, yard);
		if (fill == null || fill.water() < 1 && !fill.fluid().is(FluidTags.WATER)) {
			return ItemStack.EMPTY;
		}
		pour(level, yard, fill.fluid(), -1);
		return new ItemStack(fill.fluid().getBucket());
	}

	/** Выливает ведро туда, где эта жидкость уже есть: в залитый трюм или в море у борта. {@code false} — её там нет, и в клетке появится блок. */
	public static boolean empty(Level level, BlockPos yard, Fluid fluid) {
		FluidState there = Yard.contains(yard) ? level.getFluidState(yard) : null;
		if (there == null || !Depths.lent(there) || !there.getType().isSame(fluid)) {
			return false;
		}
		if (Depths.reach(level, yard) != null) {
			pour(level, yard, fluid, 1);
		}
		return true;
	}

	/** Тот же блок без своей воды: поставленный в натёкшую её не получает, иначе вода бралась бы из ничего. */
	public static BlockState bare(BlockState state) {
		return state.trySetValue(BlockStateProperties.WATERLOGGED, false);
	}

	/**
	 * Растечётся ли жидкость с палубы в эту клетку двора. С морем у борта и с натёкшей в трюм она сливается, сквозь землю не льётся, а
	 * ниже киля не свисает: иначе за кораблём по воздуху волочился бы водопад.
	 */
	public static boolean flows(Level level, BlockPos yard) {
		Construct construct = Constructs.at(level, yard);
		if (construct == null || Depths.lent(level.getFluidState(yard))) {
			return false;
		}
		AABB box = construct.solid();
		int x = yard.getX() - construct.zero.getX(), y = yard.getY() - construct.zero.getY(), z = yard.getZ() - construct.zero.getZ();
		return y >= box.minY && x >= box.minX - 1 && x <= box.maxX && z >= box.minZ - 1 && z <= box.maxZ
				&& !level.getBlockState(BlockPos.containing(construct.toWorld(Vec3.atCenterOf(yard)))).blocksMotion();
	}

	/**
	 * Губка на корабле вбирает воду, которой коснулась: из отсека, где стоит, или из моря за бортом.
	 *
	 * @param around как она вбирает блоки воды вокруг клетки: это правило самой игры
	 */
	public static boolean soak(Level level, BlockPos yard, Predicate<BlockPos> around) {
		BlockPos cell = Depths.beside(level, yard, FluidTags.WATER);
		if (cell == null) {
			return false;
		}
		Rooms.Fill fill = Depths.reach(level, cell);
		if (fill == null) {
			BlockPos sea = Depths.source(level, cell);
			return sea != null && (dry(level, sea) | around.test(sea));
		}
		pour(level, cell, fill.fluid(), -SPONGE);
		return true;
	}

	/** Забирает воду из одной клетки. Игра ищет её только вокруг губки: в клетке самой губки у неё воды быть не может. */
	private static boolean dry(Level level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!state.getFluidState().is(FluidTags.WATER)) {
			return false;
		}
		if (state.getBlock() instanceof BucketPickup pickup && !pickup.pickupBlock(null, level, pos, state).isEmpty()) {
			return true;
		}
		if (!state.liquid() && !state.is(Blocks.KELP) && !state.is(Blocks.KELP_PLANT) && !state.is(Blocks.SEAGRASS) && !state.is(Blocks.TALL_SEAGRASS)) {
			return false;
		}
		Block.dropResources(state, level, pos);
		return level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
	}

	private static void pour(Level level, BlockPos yard, Fluid fluid, float blocks) {
		if (level instanceof ServerLevel server) {
			ServerConstructs.of(server).pour(yard, fluid, blocks);
		}
	}
}
