package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.engine.protocol.Bend;
import dev.dragonfly.engine.protocol.Pose;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;

/**
 * Изгиб верёвки на ребре блока. Помнит он сам блок, а не место в движке: блок переедет — переедет и изгиб.
 *
 * @param cell  клетка мира или двора
 * @param low   ближний угол коробки, которую верёвка огибает, 1/256 блока от угла клетки
 * @param high  дальний
 * @param axis  вдоль какой оси ребро
 * @param side  с какой оно стороны коробки по двум следующим по кругу осям: бит 1 — с дальней по первой, 2 — по второй
 * @param along место вдоль ребра, блоков от угла клетки
 */
record Kink(BlockPos cell, Vec3i low, Vec3i high, int axis, int side, double along) {
	private static final int PARTS = 256;
	/** Середина верёвки идёт в стольких блоках от ребра: это половина её толщины. */
	private static final double THICK = 1 / 16.0;

	static final Codec<Kink> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("cell").forGetter(Kink::cell),
			Vec3i.CODEC.fieldOf("low").forGetter(Kink::low),
			Vec3i.CODEC.fieldOf("high").forGetter(Kink::high),
			Codec.intRange(0, 2).fieldOf("axis").forGetter(Kink::axis),
			Codec.intRange(0, 3).fieldOf("side").forGetter(Kink::side),
			Codec.DOUBLE.fieldOf("along").forGetter(Kink::along)
	).apply(i, Kink::new));

	/** @param zero откуда движок считает блоки этого тела: от нуля конструкции или мира */
	static Kink of(Bend bend, Vec3i zero) {
		int block = bend.axis == 0 ? bend.blockX : bend.axis == 1 ? bend.blockY : bend.blockZ;
		return new Kink(new BlockPos(bend.blockX, bend.blockY, bend.blockZ).offset(zero), new Vec3i(bend.lowX, bend.lowY, bend.lowZ),
				new Vec3i(bend.highX, bend.highY, bend.highZ), bend.axis, bend.side, Pose.blocks(bend.along) - block);
	}

	/** Он же для движка. */
	Bend bend(long body, Vec3i zero) {
		Bend bend = new Bend();
		BlockPos block = cell.subtract(zero);
		bend.body = body;
		bend.blockX = block.getX();
		bend.blockY = block.getY();
		bend.blockZ = block.getZ();
		bend.lowX = low.getX();
		bend.lowY = low.getY();
		bend.lowZ = low.getZ();
		bend.highX = high.getX();
		bend.highY = high.getY();
		bend.highZ = high.getZ();
		bend.axis = axis;
		bend.side = side;
		bend.along = Pose.fixed(part(block, axis) + along);
		return bend;
	}

	/** Где здесь середина верёвки: в мире или во дворе, как и сама клетка. */
	Vec3 at() {
		double[] at = {cell.getX(), cell.getY(), cell.getZ()};
		at[axis] += along;
		for (int i = 0; i < 2; i++) {
			int other = (axis + 1 + i) % 3;
			at[other] += far(i) ? part(high, other) / (double) PARTS + THICK : part(low, other) / (double) PARTS - THICK;
		}
		return new Vec3(at[0], at[1], at[2]);
	}

	/** На дальней ли он стороне по этой из двух осей. */
	private boolean far(int other) {
		return (side >> other & 1) != 0;
	}

	/** Он же после переезда блока. */
	Kink moved(Placement there) {
		int[] from = {0, 1, 2};
		// по каким осям дальняя сторона становится ближней
		boolean[] back = new boolean[3];
		if (there.turn() == Rotation.CLOCKWISE_90 || there.turn() == Rotation.COUNTERCLOCKWISE_90) {
			from[0] = 2;
			from[2] = 0;
		}
		back[0] = there.turn() == Rotation.CLOCKWISE_90 || there.turn() == Rotation.CLOCKWISE_180;
		back[2] = there.turn() == Rotation.COUNTERCLOCKWISE_90 || there.turn() == Rotation.CLOCKWISE_180;
		int[] lows = new int[3], highs = new int[3];
		int now = 0;
		for (int i = 0; i < 3; i++) {
			int near = part(low, from[i]), end = part(high, from[i]);
			lows[i] = back[i] ? PARTS - end : near;
			highs[i] = back[i] ? PARTS - near : end;
			now = from[i] == axis ? i : now;
		}
		int sides = 0;
		for (int i = 0; i < 2; i++) {
			int other = (now + 1 + i) % 3;
			boolean was = far(from[other] == (axis + 1) % 3 ? 0 : 1);
			sides |= was != back[other] ? 1 << i : 0;
		}
		return new Kink(there.of(cell), new Vec3i(lows[0], lows[1], lows[2]), new Vec3i(highs[0], highs[1], highs[2]), now, sides, back[now] ? 1 - along : along);
	}

	private static int part(Vec3i of, int axis) {
		return axis == 0 ? of.getX() : axis == 1 ? of.getY() : of.getZ();
	}
}
