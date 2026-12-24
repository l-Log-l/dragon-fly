package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.Rotation;
import org.junit.jupiter.api.Test;

class GlueTest {
	private static Patch patch(int x1, int y1, int z1, int x2, int y2, int z2) {
		return Patch.of(new BlockPos(x1, y1, z1), new BlockPos(x2, y2, z2));
	}

	/** Держит то, что пересекается или стоит вплотную. Через ребро, угол и просвет — нет. */
	@Test
	void glue_holds_through_faces_only() {
		Patch one = patch(0, 0, 0, 3, 3, 3);
		assertTrue(one.joins(patch(2, 2, 2, 9, 9, 9)), "пересекаются");
		assertTrue(one.joins(patch(4, 0, 0, 5, 3, 3)), "грань к грани");
		assertTrue(one.joins(patch(-1, 3, 3, -1, 3, 3)), "вплотную одной клеткой");
		assertFalse(one.joins(patch(4, 4, 0, 5, 5, 3)), "ребром");
		assertFalse(one.joins(patch(4, 4, 4, 5, 5, 5)), "углом");
		assertFalse(one.joins(patch(5, 0, 0, 6, 3, 3)), "через клетку");
		assertFalse(patch(Integer.MIN_VALUE / 2, 0, 0, Integer.MIN_VALUE / 2, 0, 0).joins(patch(Integer.MAX_VALUE / 2, 0, 0, Integer.MAX_VALUE / 2, 0, 0)), "с краю на край");
	}

	/** Цепочка находится вся, в каком бы порядке её ни клеили, а чужое — нет. */
	@Test
	void a_chain_holds_together() {
		Patch near = patch(1, 0, 0, 1, 5, 0), next = patch(2, 5, 0, 9, 5, 0), far = patch(9, 6, 0, 9, 9, 0), other = patch(0, 0, 5, 9, 9, 9);
		List<Patch> held = Glue.around(List.of(far, other, next, near), BlockPos.ZERO);
		assertEquals(List.of(near, next, far), held);
		assertEquals(List.of(), Glue.around(List.of(far, other, next), BlockPos.ZERO));
	}

	/** Углы области после поворота остаются углами. */
	@Test
	void a_patch_turns_with_its_blocks() {
		Placement there = new Placement(new Vec3i(10, 0, 10), Rotation.CLOCKWISE_90, new Vec3i(-5, 64, 7));
		Patch patch = patch(8, 1, 9, 13, 4, 10), now = patch.at(there);
		for (BlockPos cell : BlockPos.betweenClosed(patch.low(), patch.high())) {
			assertTrue(now.contains(there.of(cell)), "клетка " + cell);
		}
		assertEquals(patch.volume(), now.volume());
		assertEquals(patch, now.at(there.back()));
	}

	/** Записанное на диск читается таким же. */
	@Test
	void glue_survives_the_disk() {
		Glue glue = new Glue();
		glue.add(patch(-29_999_900, -64, 5, -29_999_800, 319, 9));
		glue.add(patch(30_005_504, 128, -29_990_000, 30_005_510, 130, -29_989_990));
		Glue read = Glue.CODEC.parse(NbtOps.INSTANCE, Glue.CODEC.encodeStart(NbtOps.INSTANCE, glue).getOrThrow()).getOrThrow();
		assertEquals(glue.all(), read.all());
	}
}
