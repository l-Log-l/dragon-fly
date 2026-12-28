package dev.dragonfly.construct;

import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Struck;
import dev.dragonfly.net.QuakePayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Удары, о которых рассказал движок: за тик их бывают сотни, а слышно и видно — немногие. */
public final class Blows {
	/** Слышно не больше стольких ударов за тик, а одну и ту же пару — не чаще раза в столько тиков. */
	private static final int HEARD = 8, PAUSE = 4;

	/** Удар двух тел за тик. {@code normal} — от второго к первому. */
	public record Blow(long a, long b, BlockPos blockA, BlockPos blockB, Vec3 point, Vec3 normal, double energy, double mass) {
		/** Он же, если смотреть со стороны второго. */
		public Blow reversed() {
			return new Blow(b, a, blockB, blockA, point, normal.reverse(), energy, mass);
		}

		/**
		 * Что о нём рассказать игрокам.
		 *
		 * @param frame  где первое из тел; {@code null} — его уже нет
		 * @param center и где у него центр масс, от нуля
		 * @param ground обо что оно ударилось; {@code null} — этого блока уже нет
		 */
		public QuakePayload told(int step, @Nullable Frame frame, Vec3 center, @Nullable BlockState ground, @Nullable BlockState fallen) {
			BlockState air = Blocks.AIR.defaultBlockState();
			return new QuakePayload(step, frame == null ? point : middle(frame, center), normal.toVector3f(), (float) energy, (float) mass, Objects.requireNonNullElse(ground, air),
					Objects.requireNonNullElse(fallen, air), Math.max(a, 0));
		}

		/**
		 * Ударяется обычно угол, а грохочет и пылит всё, что упало: место удара сдвигают под его середину, но не дальше того, что остановилось. Если
		 * упавшее накренилось, прижато не всё его дно, и середина прижатого — там, где до земли остался блок.
		 *
		 * @param frame  где первое из тел
		 * @param center и где у него центр масс, от нуля
		 */
		private Vec3 middle(Frame frame, Vec3 center) {
			Vec3 aside = frame.out(center.x, center.y, center.z).subtract(point);
			aside = aside.subtract(normal.scale(aside.dot(normal)));
			Vec3 up = frame.turnIn(normal);
			double flat = Math.min(Math.max(Math.abs(up.x), Math.max(Math.abs(up.y), Math.abs(up.z))), 1), lean = Math.sqrt(1 - flat * flat) / flat;
			return point.add(aside.scale(Math.min(1, Math.min(1.5 * new Tremor(energy, mass).size(), 1 / Math.max(lean, 1e-6)) / Math.max(aside.length(), 1e-6))));
		}
	}

	private record Pair(long a, long b) {
		static Pair of(long a, long b) {
			return new Pair(Math.min(a, b), Math.max(a, b));
		}
	}

	private final Map<Pair, Blow> now = new HashMap<>();
	/** Когда пара тел ударялась в последний раз и с какой силой. */
	private final Map<Pair, Blow> heard = new HashMap<>();
	private long quietUntil;

	public void struck(Struck one) {
		if (one.energy >= Tremor.QUIET) {
			// масса, у которой с такой скоростью как раз столько энергии: столько и остановилось
			now.put(Pair.of(one.a, one.b), new Blow(one.a, one.b, new BlockPos(one.blockAX, one.blockAY, one.blockAZ), new BlockPos(one.blockBX, one.blockBY, one.blockBZ),
					new Vec3(Pose.blocks(one.pointX), Pose.blocks(one.pointY), Pose.blocks(one.pointZ)), new Vec3(one.normalX, one.normalY, one.normalZ), one.energy, 2 * one.energy / (one.speed * one.speed)));
		}
	}

	/** Какие из ударов этого тика стоит показать, от сильного к слабому. */
	public List<Blow> loud(long time) {
		if (now.isEmpty()) {
			return List.of();
		}
		if (time >= quietUntil) {
			heard.clear();
			quietUntil = time + PAUSE;
		}
		List<Blow> all = new ArrayList<>(now.values()), loud = new ArrayList<>();
		now.clear();
		all.sort(Comparator.comparingDouble(Blow::energy).reversed());
		for (Blow blow : all) {
			Pair pair = Pair.of(blow.a, blow.b);
			Blow last = heard.get(pair);
			// лёгкое дребезжит, и каждый его стук отдельно не слышен
			if (blow.energy < Tremor.LEAST && last != null && blow.energy < last.energy * 4) {
				continue;
			}
			if (loud.size() == HEARD) {
				break;
			}
			heard.put(pair, blow);
			loud.add(blow);
		}
		return loud;
	}
}
