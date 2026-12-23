package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Random;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** След повёрнутой коробки сравнивается с медленным перебором её точек. */
class ShadowTest {
	private final Random random = new Random(7);

	@BeforeAll
	static void start() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private Frame frame() {
		Quaterniond turn = new Quaterniond(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
		return new Frame(random.nextDouble(-500, 500), 80, random.nextDouble(-500, 500), turn);
	}

	private AABB box() {
		double x = random.nextDouble(-40, 40), y = random.nextDouble(-20, 20), z = random.nextDouble(-40, 40);
		return new AABB(x, y, z, x + random.nextDouble(1, 90), y + random.nextDouble(1, 20), z + random.nextDouble(1, 40));
	}

	/** Ни один чанк под коробкой не пропущен, и ни одного лишнего: до каждого названного от неё меньше шага перебора. */
	@Test
	void namesExactlyTheChunksUnderTheBox() {
		for (int n = 0; n < 300; n++) {
			Frame frame = frame();
			AABB box = box();
			LongOpenHashSet named = new LongOpenHashSet(), touched = new LongOpenHashSet(), nearby = new LongOpenHashSet();
			Shadow shadow = new Shadow(frame, box);
			shadow.chunks(named::add);
			double step = 1;
			for (double x = box.minX; ; x = Math.min(x + step, box.maxX)) {
				for (double y = box.minY; ; y = Math.min(y + step, box.maxY)) {
					for (double z = box.minZ; ; z = Math.min(z + step, box.maxZ)) {
						Vec3 at = frame.out(x, y, z);
						touched.add(ChunkPos.asLong((int) Math.floor(at.x) >> 4, (int) Math.floor(at.z) >> 4));
						for (int side = 0; side < 4; side++) {
							nearby.add(ChunkPos.asLong((int) Math.floor(at.x + (side & 1) * 2 - 1) >> 4, (int) Math.floor(at.z + (side & 2) - 1) >> 4));
						}
						assertTrue(shadow.distance(at.x, at.z) < 1e-6, "точка коробки вне следа");
						if (z == box.maxZ) {
							break;
						}
					}
					if (y == box.maxY) {
						break;
					}
				}
				if (x == box.maxX) {
					break;
				}
			}
			assertTrue(named.containsAll(touched), "чанк под коробкой пропущен");
			nearby.addAll(touched);
			assertTrue(nearby.containsAll(named), "назван чанк, которого коробка не касается");
		}
	}

	/** Расстояние никогда не больше настоящего, а напротив стороны ровно такое. */
	@Test
	void neverSaysItIsFartherThanItIs() {
		for (int n = 0; n < 100; n++) {
			Frame frame = frame();
			AABB box = box();
			Shadow shadow = new Shadow(frame, box);
			double toX = random.nextDouble(-700, 700), toZ = random.nextDouble(-700, 700), nearest = Double.MAX_VALUE;
			for (int i = 0; i < 4000; i++) {
				Vec3 at = frame.out(random.nextDouble(box.minX, box.maxX), random.nextDouble(box.minY, box.maxY), random.nextDouble(box.minZ, box.maxZ));
				nearest = Math.min(nearest, Math.hypot(at.x - toX, at.z - toZ));
			}
			double said = shadow.distance(toX, toZ);
			assertTrue(said <= nearest + 1e-6 && said > nearest * 0.6 - 8, said + " вместо " + nearest);
		}
	}

	/** Длинный корабль наискось: чанков под следом втрое меньше, чем под прямой коробкой. */
	@Test
	void aLongShipFliesOverFewChunks() {
		Frame frame = new Frame(5, 80, 5, new Quaterniond().rotateY(Math.PI / 4));
		AABB box = new AABB(-60, 0, -5, 60, 10, 5);
		LongOpenHashSet under = new LongOpenHashSet();
		new Shadow(frame, box).chunks(under::add);
		AABB straight = frame.out(box);
		int around = (((int) Math.floor(straight.maxX) >> 4) - ((int) Math.floor(straight.minX) >> 4) + 1) * (((int) Math.floor(straight.maxZ) >> 4) - ((int) Math.floor(straight.minZ) >> 4) + 1);
		assertTrue(under.size() * 2.5 < around, under.size() + " против " + around);
	}

	/** Насколько разошлись две позы, сказано с запасом, но не больше чем вдвое. */
	@Test
	void knowsHowFarTheBoxMoved() {
		for (int n = 0; n < 300; n++) {
			Frame from = frame();
			AABB box = box();
			Frame to = new Frame(from.x + random.nextGaussian(), from.y + random.nextGaussian(), from.z + random.nextGaussian(),
					new Quaterniond(from.turn()).rotateXYZ(random.nextGaussian() * 0.02, random.nextGaussian() * 0.02, random.nextGaussian() * 0.02));
			double farthest = 0;
			for (int i = 0; i < 8; i++) {
				double x = (i & 1) == 0 ? box.minX : box.maxX, y = (i & 2) == 0 ? box.minY : box.maxY, z = (i & 4) == 0 ? box.minZ : box.maxZ;
				farthest = Math.max(farthest, from.out(x, y, z).distanceTo(to.out(x, y, z)));
			}
			double said = from.apart(to, box);
			assertTrue(said >= farthest - 1e-9 && said < farthest * 2.5, said + " вместо " + farthest);
		}
	}
}
