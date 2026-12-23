package dev.dragonfly.client;

import dev.dragonfly.construct.Frame;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.phys.Vec3;

/**
 * Цвет травы, листвы и воды на конструкции: тот же, что у травы прямо под ней. Краска ложится вместе с сеткой секции, поэтому вся
 * конструкция покрашена в одной позе, а когда она улетит туда, где цвет заметно другой, её секции с травой собираются заново.
 */
public final class Tint {
	/** Раз во сколько тиков сверять краску. */
	private static final int AGAIN = 40;
	/** Такой разницы ещё не видно, из 255. */
	private static final int SAME = 6;

	/** Секция двора, где есть что красить, и чем. */
	private record Spot(long section, ColorResolver kind) {
	}

	/** Клетка, по которой судят о цвете всей секции: первая же покрашенная. */
	private record Sample(BlockPos yard, int color) {
	}

	/**
	 * Одна покраска.
	 *
	 * @param frame поза, в которой смотрели на цвет мира
	 */
	private record Coat(Frame frame, Map<Spot, Sample> spots) {
	}

	private final ClientConstruct construct;
	private final ClientLevel level;
	private volatile Coat coat;

	Tint(ClientConstruct construct) {
		this.construct = construct;
		level = (ClientLevel) construct.level();
		coat = new Coat(construct.frame(), new ConcurrentHashMap<>());
	}

	/** Цвет в этой клетке двора. Спросить можно из любого потока. */
	public int color(BlockPos yard, ColorResolver kind) {
		Coat now = coat;
		int color = look(now.frame, yard, kind);
		Spot spot = new Spot(SectionPos.asLong(yard), kind);
		if (!now.spots.containsKey(spot)) {
			now.spots.put(spot, new Sample(yard.immutable(), color));
		}
		return color;
	}

	private int look(Frame frame, BlockPos yard, ColorResolver kind) {
		Vec3 at = Vec3.atCenterOf(yard).subtract(Vec3.atLowerCornerOf(construct.zero));
		return level.getBlockTint(BlockPos.containing(frame.out(at.x, at.y, at.z)), kind);
	}

	void tick() {
		if ((level.getGameTime() + construct.plot) % AGAIN != 0) {
			return;
		}
		Coat old = coat;
		Frame here = construct.frame();
		for (Map.Entry<Spot, Sample> entry : old.spots.entrySet()) {
			if (differ(entry.getValue().color, look(here, entry.getValue().yard, entry.getKey().kind))) {
				coat = new Coat(here, new ConcurrentHashMap<>());
				for (Spot spot : old.spots.keySet()) {
					construct.model.repaint(spot.section);
				}
				return;
			}
		}
	}

	private static boolean differ(int one, int two) {
		return Math.abs(ARGB.red(one) - ARGB.red(two)) > SAME || Math.abs(ARGB.green(one) - ARGB.green(two)) > SAME || Math.abs(ARGB.blue(one) - ARGB.blue(two)) > SAME;
	}
}
