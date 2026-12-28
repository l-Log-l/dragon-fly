package dev.dragonfly.client.rubble;

import java.util.List;
import net.minecraft.client.Minecraft;

/** Проверкам видно и то, что наружу не отдано: сами осколки. */
public final class Seen {
	private Seen() {
	}

	/** Какая доля осколков сейчас выше этого. */
	public static double above(double y) {
		List<Chip> chips = Rubble.of(Minecraft.getInstance().level).chips();
		return (double) chips.stream().filter(chip -> chip.y > y).count() / Math.max(chips.size(), 1);
	}
}
