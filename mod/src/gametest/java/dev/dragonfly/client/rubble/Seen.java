package dev.dragonfly.client.rubble;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/** Проверкам видно и то, что наружу не отдано: сами осколки. */
public final class Seen {
	private Seen() {
	}

	/** Сколько осколков сейчас не дальше стольких блоков от этой точки. */
	public static int near(Vec3 at, double far) {
		return (int) Rubble.of(Minecraft.getInstance().level).chips().stream().filter(chip -> at.closerThan(new Vec3(chip.x, chip.y, chip.z), far)).count();
	}

	/** Какая доля осколков сейчас выше этого. */
	public static double above(double y) {
		List<Chip> chips = Rubble.of(Minecraft.getInstance().level).chips();
		return (double) chips.stream().filter(chip -> chip.y > y).count() / Math.max(chips.size(), 1);
	}
}
