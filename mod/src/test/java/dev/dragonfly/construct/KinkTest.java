package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.JsonOps;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class KinkTest {
	private static final int ROUNDS = 20_000;

	private static BlockPos cell(Random random) {
		return new BlockPos(random.nextInt(-90, 90), random.nextInt(-90, 90), random.nextInt(-90, 90));
	}

	private static Kink kink(Random random) {
		int[] low = new int[3], high = new int[3];
		for (int i = 0; i < 3; i++) {
			low[i] = random.nextInt(256);
			high[i] = random.nextInt(low[i] + 1, 257);
		}
		return new Kink(cell(random), new Vec3i(low[0], low[1], low[2]), new Vec3i(high[0], high[1], high[2]), random.nextInt(3), random.nextInt(4), random.nextDouble());
	}

	/** Как бы ни повернулся блок, верёвка огибает его там же: переехавший изгиб — ровно там, куда переехала бы сама эта точка. */
	@Test
	void it_goes_where_its_block_goes() {
		Random random = new Random(11);
		for (int i = 0; i < ROUNDS; i++) {
			Kink kink = kink(random);
			Placement there = new Placement(cell(random), Rotation.values()[random.nextInt(4)], cell(random));
			Vec3 from = kink.at().subtract(Vec3.atLowerCornerOf(there.from())), to = there.frame().out(from.x, from.y, from.z);
			Kink moved = kink.moved(there);
			assertTrue(moved.at().distanceTo(to) < 1e-9, () -> kink + " поехал " + there + " и встал в " + moved.at() + ", а не в " + to);
			Kink back = moved.moved(there.back());
			assertEquals(kink.along(), back.along(), 1e-12);
			assertEquals(kink, new Kink(back.cell(), back.low(), back.high(), back.axis(), back.side(), kink.along()));
		}
	}

	/** Рассказанный движку и услышанный от него, записанный на диск и прочитанный — это тот же изгиб. */
	@Test
	void it_survives_the_engine_and_the_disk() {
		Random random = new Random(12);
		for (int i = 0; i < ROUNDS / 10; i++) {
			Kink kink = kink(random);
			BlockPos zero = cell(random);
			Kink heard = Kink.of(kink.bend(7, zero), zero);
			assertEquals(kink.along(), heard.along(), 1e-9);
			assertEquals(kink, new Kink(heard.cell(), heard.low(), heard.high(), heard.axis(), heard.side(), kink.along()));
			assertEquals(kink, Kink.CODEC.parse(JsonOps.INSTANCE, Kink.CODEC.encodeStart(JsonOps.INSTANCE, kink).getOrThrow()).getOrThrow());
		}
	}
}
