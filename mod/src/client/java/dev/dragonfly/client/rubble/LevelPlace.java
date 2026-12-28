package dev.dragonfly.client.rubble;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.Hull;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Мир вокруг игрока. */
record LevelPlace(ClientLevel level) implements Place {
	@Override
	public BlockGetter blocks() {
		return level;
	}

	@Override
	public Iterable<? extends Hull> near(double x, double y, double z) {
		return ClientConstructs.of(level).about(x, y, z);
	}

	@Override
	public @Nullable Hull hull(long id) {
		return ClientConstructs.of(level).get(id);
	}

	@Override
	public @Nullable Hull owner(double x, double z) {
		return Constructs.at(level, x, z);
	}

	@Override
	public @Nullable Hull whose(double x, double z) {
		return ClientConstructs.of(level).whose(x, z);
	}

	@Override
	public boolean wet(BlockPos cell, double x, double y, double z) {
		FluidState fluid = level.getFluidState(cell);
		return !fluid.isEmpty() && !Depths.at(level, cell.immutable(), x, y, z, fluid).isEmpty();
	}

	@Override
	public boolean rains(BlockPos cell) {
		return level.isRainingAt(cell);
	}

	@Override
	public int light(BlockPos cell) {
		return LevelRenderer.getLightColor(level, cell);
	}

	@Override
	public int tint(BlockState state, BlockPos pos) {
		return Minecraft.getInstance().getBlockColors().getColor(state, level, pos, 0);
	}

	@Override
	public double far(Vec3 at) {
		return Minecraft.getInstance().gameRenderer.getMainCamera().position().distanceTo(at);
	}

	@Override
	public RandomSource random() {
		return level.getRandom();
	}

	@Override
	public void knock(BlockState of, double size, double speed, BlockState on, double moment, double x, double y, double z) {
		Studio.get().knock(Minecraft.getInstance(), of, size, speed, on, moment, x, y, z);
	}
}
