package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.dragonfly.construct.Tremor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.joml.Vector3d;

/**
 * Как один удар качает взгляд.
 *
 * @param start  когда он дошёл, тиков
 * @param force  от 0 до 1
 * @param phases у каждой оси по две: колебания не должны повторяться
 */
public record Shake(double start, double force, double rate, double fade, double[] phases) {
	/** Самый сильный удар поворачивает взгляд на столько градусов: вверх и вниз, набок, в стороны. */
	private static final double PITCH = 2, ROLL = 1.3, YAW = 0.8;
	/** За столько секунд дрожь набирает силу. */
	private static final double RISES = 0.02;

	public static Shake of(Tremor tremor, double start, double force, RandomSource random) {
		double[] phases = new double[6];
		Arrays.setAll(phases, i -> random.nextDouble() * Mth.TWO_PI);
		// начинается удар с рывка вверх или вниз, а дальше качает как придётся
		phases[0] = phases[1] = random.nextBoolean() ? 0 : Mth.PI;
		return new Shake(start, force, tremor.rate(), tremor.fade(), phases);
	}

	/** Сила в этот миг, от 0 до 1. */
	double strength(double now) {
		double seconds = (now - start) / 20;
		return seconds <= 0 ? 0 : force * (1 - Math.exp(-seconds / RISES)) * Math.exp(-seconds / fade);
	}

	/** Качка по одной из осей, от −1 до 1. */
	private double sway(double now, int axis) {
		double turn = Mth.TWO_PI * rate * (now - start) / 20;
		return 0.65 * Math.sin(turn + phases[2 * axis]) + 0.35 * Math.sin(1.63 * turn + phases[2 * axis + 1]);
	}

	/** Все удары, которые ещё чувствуются. */
	public static final class Shakes {
		private final List<Shake> all = new ArrayList<>();

		public void add(Shake one) {
			all.add(one);
		}

		public void clear() {
			all.clear();
		}

		/** Забывает те, что уже затихли. */
		public void settle(double now) {
			all.removeIf(shake -> shake.start < now && shake.strength(now) < 1e-3);
		}

		/** Как сильно сейчас трясёт, от 0 до 1. Это размах качки: сам наклон в каждый миг свой. */
		public double force(double now) {
			return Math.min(Math.sqrt(square(now)), 1);
		}

		private double square(double now) {
			double sum = 0;
			for (Shake shake : all) {
				sum += Mth.square(shake.strength(now));
			}
			return sum;
		}

		/** На сколько градусов повёрнут сейчас взгляд: вверх и вниз, в стороны, набок. */
		public Vector3d turn(double now) {
			Vector3d turn = new Vector3d();
			for (Shake shake : all) {
				double strength = shake.strength(now);
				turn.add(strength * shake.sway(now, 0) * PITCH, strength * shake.sway(now, 2) * YAW, strength * shake.sway(now, 1) * ROLL);
			}
			// сколько бы ударов ни сошлось, сильнее одного самого сильного не тряхнёт
			return turn.div(Math.max(Math.sqrt(square(now)), 1));
		}

		/** @param part во сколько раз слабее */
		void turn(PoseStack stack, double now, double part) {
			if (!all.isEmpty() && part > 0) {
				Vector3d turn = turn(now).mul(part);
				stack.mulPose(Axis.XP.rotationDegrees((float) turn.x));
				stack.mulPose(Axis.YP.rotationDegrees((float) turn.y));
				stack.mulPose(Axis.ZP.rotationDegrees((float) turn.z));
			}
		}
	}
}
