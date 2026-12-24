package dev.dragonfly.client.rubble;

import java.util.List;

/** Проверкам видно и то, что наружу не отдано: сами осколки. */
public final class Seen {
	private Seen() {
	}

	/** Какая доля осколков сейчас выше этого. */
	public static double above(double y) {
		List<Chip> chips = Rubble.get().chips();
		return (double) chips.stream().filter(chip -> chip.y > y).count() / Math.max(chips.size(), 1);
	}
}
