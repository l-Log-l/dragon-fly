package dev.dragonfly.construct;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Динамит, который разбило ударом: он взрывается сразу, а с ним и весь, что к нему вплотную. Большой заряд рвётся кубиками 3×3×3, от места
 * удара наружу, а сила каждого растёт как кубический корень из числа блоков: так подобны друг другу взрывы разной величины.
 */
final class Charges {
	/** Сила взрыва одного блока: та же, что у подожжённого. */
	private static final float ONE = 4;
	/** Сторона кубика, сколько кубиков рвётся за тик и сколько блоков подхватывает один удар. */
	private static final int SIDE = 3, EACH = 4, MOST = 512;

	/** Кубик заряда. {@code at} — его середина: в мире, а если есть {@code ship} — у него во дворе. */
	private record Charge(@Nullable ServerConstruct ship, Vec3 at, int blocks, @Nullable ServerPlayer by) {
	}

	private final ServerLevel level;
	private final Deque<Charge> waiting = new ArrayDeque<>();

	Charges(ServerLevel level) {
		this.level = level;
	}

	/** Взорвётся ли такой блок от удара. Динамит другого мода решает сам: сила у него своя. */
	boolean takes(BlockState state) {
		return state.getBlock().getClass() == TntBlock.class && level.getGameRules().get(GameRules.TNT_EXPLODES);
	}

	/** Этот блок динамита разбит. {@code by} — кто за удар в ответе. */
	void burst(BlockPos pos, @Nullable ServerConstruct ship, @Nullable ServerPlayer by) {
		Deque<BlockPos> next = new ArrayDeque<>(List.of(pos));
		Set<BlockPos> all = new LinkedHashSet<>(next);
		BlockPos low = pos;
		while (!next.isEmpty()) {
			BlockPos here = next.poll();
			low = BlockPos.min(low, here);
			for (Direction side : Direction.values()) {
				BlockPos there = here.relative(side);
				if (all.size() < MOST && !all.contains(there) && level.isLoaded(there) && takes(level.getBlockState(there))) {
					all.add(there);
					next.add(there);
				}
			}
		}
		Map<BlockPos, List<BlockPos>> cubes = new LinkedHashMap<>();
		for (BlockPos one : all) {
			BlockPos from = one.subtract(low);
			cubes.computeIfAbsent(new BlockPos(from.getX() / SIDE, from.getY() / SIDE, from.getZ() / SIDE), key -> new ArrayList<>()).add(one);
			level.setBlock(one, level.getFluidState(one).createLegacyBlock(), Block.UPDATE_ALL);
		}
		for (List<BlockPos> cube : cubes.values()) {
			Vec3 sum = cube.stream().map(Vec3::atCenterOf).reduce(Vec3.ZERO, Vec3::add);
			waiting.add(new Charge(ship, sum.scale(1.0 / cube.size()), cube.size(), by));
		}
	}

	/** Рвёт то, чему пора. */
	void tick() {
		for (int i = 0; i < EACH && !waiting.isEmpty(); i++) {
			Charge charge = waiting.poll();
			Vec3 at = charge.ship == null ? charge.at : charge.ship.toWorld(charge.at);
			// в мире его не будет: по нему игра узнаёт, что это динамит и чей
			PrimedTnt primed = new PrimedTnt(level, at.x, at.y, at.z, charge.by);
			level.explode(primed, at.x, at.y, at.z, ONE * (float) Math.cbrt(charge.blocks), Level.ExplosionInteraction.TNT);
		}
	}
}
