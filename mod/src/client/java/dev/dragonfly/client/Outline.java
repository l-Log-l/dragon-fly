package dev.dragonfly.client;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Контур набора блоков: рёбра, на которых его поверхность сгибается. Ровная стена любого размера — четыре линии. */
final class Outline {
	record Line(Vec3 from, Vec3 to) {
	}

	private Outline() {
	}

	static List<Line> of(LongSet cells) {
		List<Line> lines = new ArrayList<>();
		for (Direction.Axis along : Direction.Axis.values()) {
			LongOpenHashSet edges = bends(cells, along.getPositive(), next(along).getPositive(), next(next(along)).getPositive());
			for (long edge : edges) {
				if (edges.contains(BlockPos.offset(edge, along.getNegative()))) {
					continue; // эту линию начнёт более раннее ребро
				}
				int length = 1;
				while (edges.contains(BlockPos.offset(edge, along.choose(length, 0, 0), along.choose(0, length, 0), along.choose(0, 0, length)))) {
					length++;
				}
				Vec3 from = Vec3.atLowerCornerOf(BlockPos.of(edge));
				lines.add(new Line(from, from.relative(along.getPositive(), length)));
			}
		}
		return lines;
	}

	private static Direction.Axis next(Direction.Axis axis) {
		return Direction.Axis.VALUES[(axis.ordinal() + 1) % 3];
	}

	/** Рёбра вдоль одной оси, у которых сгибается поверхность. Ребро зовётся блоком, у чьего нижнего угла оно начинается. */
	private static LongOpenHashSet bends(LongSet cells, Direction along, Direction one, Direction other) {
		LongOpenHashSet edges = new LongOpenHashSet();
		for (long cell : cells) {
			for (int corner = 0; corner < 4; corner++) {
				long edge = cell;
				edge = (corner & 1) == 0 ? edge : BlockPos.offset(edge, one);
				edge = (corner & 2) == 0 ? edge : BlockPos.offset(edge, other);
				long beside = BlockPos.offset(edge, one.getOpposite());
				boolean a = cells.contains(edge), b = cells.contains(beside);
				boolean c = cells.contains(BlockPos.offset(edge, other.getOpposite())), d = cells.contains(BlockPos.offset(beside, other.getOpposite()));
				// вокруг ребра четыре блока; занят один или три — это угол, два накрест — они там касаются
				if ((a ^ b ^ c ^ d) || a == d && b == c && a != b) {
					edges.add(edge);
				}
			}
		}
		return edges;
	}

	/** Рёбра коробки. */
	static List<Line> of(AABB box) {
		List<Line> lines = new ArrayList<>();
		for (int corner = 0; corner < 8; corner++) {
			Vec3 from = new Vec3((corner & 1) == 0 ? box.minX : box.maxX, (corner & 2) == 0 ? box.minY : box.maxY, (corner & 4) == 0 ? box.minZ : box.maxZ);
			if ((corner & 1) == 0) {
				lines.add(new Line(from, new Vec3(box.maxX, from.y, from.z)));
			}
			if ((corner & 2) == 0) {
				lines.add(new Line(from, new Vec3(from.x, box.maxY, from.z)));
			}
			if ((corner & 4) == 0) {
				lines.add(new Line(from, new Vec3(from.x, from.y, box.maxZ)));
			}
		}
		return lines;
	}
}
