package dev.dragonfly.client.rubble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.construct.Frame;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

/** Очертание упавшего: где кончается его тень, если смотреть вдоль удара. */
class OutlineTest {
	private final Random random = new Random(11);

	private Vec3 way() {
		return new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
	}

	/** Куб стоит ровно: до стены ровно полкуба, до угла — в корень из двух раз дальше, а над дном — весь куб. */
	@Test
	void aLevelCubeEndsAtItsWalls() {
		Outline outline = new Outline(Frame.at(100, 60, -30), new AABB(0, 0, 0, 10, 10, 10), new Vec3(0, 1, 0));
		Vec3 below = new Vec3(105, 60, -25);
		assertEquals(5, outline.reach(below, new Vec3(1, 0, 0)), 1e-9);
		assertEquals(5 * Math.sqrt(2), outline.reach(below, new Vec3(1, 0, 1).normalize()), 1e-9);
		assertEquals(8, outline.reach(below.add(3, 0, 0), new Vec3(-1, 0, 0)), 1e-9);
		assertEquals(10, outline.top(below), 1e-9);
		assertTrue(outline.side(below.add(5, 0, 1)).distanceTo(new Vec3(1, 0, 0)) < 1e-9);
		assertTrue(outline.side(below.add(2, 0, -5)).distanceTo(new Vec3(0, 0, -1)) < 1e-9);
		assertTrue(Double.isNaN(outline.top(below.add(6, 0, 0))));
	}

	/** Для любого поворота и взгляда: до края коробка над местом ещё есть, а сразу за ним её уже нет. */
	@Test
	void theEdgeIsWhereTheBoxEnds() {
		for (int n = 0; n < 2000; n++) {
			Quaterniond turn = new Quaterniond(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
			AABB box = new AABB(-random.nextDouble(20), -random.nextDouble(20), -random.nextDouble(20), 1 + random.nextDouble(20), 1 + random.nextDouble(20), 1 + random.nextDouble(20));
			Frame frame = new Frame(random.nextDouble(-500, 500), 70, random.nextDouble(-500, 500), turn);
			Vec3 up = way(), side = way().cross(up).normalize();
			Outline outline = new Outline(frame, box, up);
			Vec3 from = frame.out(random.nextDouble(box.minX, box.maxX), random.nextDouble(box.minY, box.maxY), random.nextDouble(box.minZ, box.maxZ)).subtract(up.scale(50));
			double reach = outline.reach(from, side);
			assertTrue(reach >= 0 && !Double.isNaN(outline.top(from.add(side.scale(reach - 1e-6)))), "край ближе настоящего");
			assertTrue(Double.isNaN(outline.top(from.add(side.scale(reach + 1e-6)))), "край дальше настоящего");
			// и верх там, где кончается сама коробка
			Vec3 high = frame.in(from.x + up.x * outline.top(from), from.y + up.y * outline.top(from), from.z + up.z * outline.top(from));
			assertTrue(box.inflate(1e-6).contains(high) && !box.deflate(1e-6).contains(high), "верх не на коробке: " + high);
			assertEquals(1, outline.side(from.add(side.scale(reach))).length(), 1e-9);
			assertTrue(outline.side(from.add(side.scale(reach))).dot(side) > 0, "сторона смотрит внутрь");
		}
	}
}
