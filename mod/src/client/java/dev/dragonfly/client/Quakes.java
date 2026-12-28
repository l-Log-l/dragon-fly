package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.dragonfly.Tuning;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.rubble.Rubble;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Tremor;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Удары рядом с игроком: слышно их, чувствуется дрожь под ногами, видно пыль и осколки. Сами удары считает движок на сервере, как
 * они отдаются вокруг — {@link Tremor}, звук собирает {@link Studio}, пыль поднимает {@link Rubble}, а здесь всё это достаётся тому,
 * кто стоит в своём месте.
 *
 * <p>Взгляд при этом только поворачивается, и мир вместе с рукой — как от урона у самой игры, — а прицел остаётся. Сила дрожи зависит
 * от того же ползунка «Наклон при уроне» и от своего: на нуле не трясёт совсем.
 */
public final class Quakes {
	private static final Quakes INSTANCE = new Quakes();
	/** Грохот и дрожь приходят не сразу: столько блоков они проходят за тик. */
	private static final double SPEED = 17;
	/** Самый сильный удар поворачивает взгляд на столько градусов: вверх и вниз, набок, в стороны. */
	private static final double PITCH = 2, ROLL = 1.3, YAW = 0.8;
	/** За столько секунд дрожь набирает силу. */
	private static final double RISES = 0.02;
	/** Тот, кто летит, чувствует только воздух. */
	private static final double ALOFT = 0.5;
	/** Удар заглушает следующие. Вдвое сильнее его слышно сразу, такой же — через три тика, вдесятеро слабее — через полсекунды с лишним. */
	private static final double DEAFENS = 2, RECOVERS = 0.8;
	/** Ближе стольких блоков громче уже не становится. */
	private static final double CLOSE = 3;

	/** @param phases у каждой оси по две: колебания не должны повторяться */
	private record Shake(double start, double force, double rate, double fade, double[] phases) {
		double strength(double seconds) {
			return seconds <= 0 ? 0 : force * (1 - Math.exp(-seconds / RISES)) * Math.exp(-seconds / fade);
		}

		/** Качка по одной из осей, от −1 до 1. */
		double sway(double seconds, int axis) {
			return 0.65 * Math.sin(Mth.TWO_PI * rate * seconds + phases[2 * axis]) + 0.35 * Math.sin(Mth.TWO_PI * rate * 1.63 * seconds + phases[2 * axis + 1]);
		}
	}

	/** Весть об ударе, который на экране ещё не случился. */
	private record Told(int step, Runnable act) {
	}

	private final List<Told> told = new ArrayList<>();
	private final List<Shake> shakes = new ArrayList<>();
	/** Какой силы звук у самого уха сейчас потонул бы в прежних: в ударах о то же вещество, а хруст — в хрусте. */
	private final Map<Object, Double> deaf = new HashMap<>();
	private @Nullable ClientLevel level;
	private int time;

	private Quakes() {
	}

	public static Quakes get() {
		return INSTANCE;
	}

	void tick(Minecraft client) {
		if (level != client.level) {
			level = client.level;
			told.clear();
			shakes.clear();
			deaf.clear();
		}
		if (client.isPaused() || level == null) {
			return;
		}
		ClientConstructs constructs = ClientConstructs.of(level);
		told.removeIf(one -> {
			boolean now = constructs.shows(one.step);
			if (now) {
				one.act.run();
			}
			return now;
		});
		time++;
		deaf.replaceAll((kind, now) -> now * RECOVERS);
		shakes.removeIf(shake -> shake.start < time && shake.strength((time - shake.start) / 20) < 1e-3);
	}

	/** Корабли видны с небольшим опозданием: случится это, когда упавшее коснётся земли и на экране. */
	void await(int step, Runnable act) {
		told.add(new Told(step, act));
	}

	void strike(Minecraft client, QuakePayload payload) {
		LocalPlayer player = client.player;
		if (player == null || client.level == null) {
			return;
		}
		Tremor tremor = new Tremor(payload.energy(), payload.mass());
		boolean first = heard(client, Materials.debris(payload.ground()), payload.at(), payload.energy(), Math.max(tremor.carries(), tremor.rumbles()));
		if (first) {
			Studio.get().strike(client, payload, tremor);
		}
		if (payload.energy() < Tremor.LEAST) {
			return;
		}
		Rubble.get().strike(client, payload, tremor, first);
		double force = tremor.felt(player.position().distanceTo(payload.at())) * (player.onGround() || player.isPassenger() ? 1 : ALOFT);
		if (force > 1e-3 && !player.isSpectator()) {
			double[] phases = new double[6];
			Arrays.setAll(phases, i -> client.level.getRandom().nextDouble() * Mth.TWO_PI);
			// начинается удар с рывка вверх или вниз, а дальше качает как придётся
			phases[0] = phases[1] = client.level.getRandom().nextBoolean() ? 0 : Mth.PI;
			shakes.add(new Shake(time + far(client, payload.at()) / SPEED, force, tremor.rate(), tremor.fade(), phases));
		}
	}

	/** Рядом что-то рассыпалось. */
	void scatter(Minecraft client, RubblePayload payload) {
		if (client.level == null || client.player == null || payload.pieces().isEmpty()) {
			return;
		}
		Vec3 middle = Vec3.ZERO;
		for (RubblePayload.Piece piece : payload.pieces()) {
			middle = middle.add(Constructs.toWorld(client.level, Vec3.atCenterOf(piece.pos())).scale(1.0 / payload.pieces().size()));
		}
		int blocks = payload.pieces().size() * payload.each();
		if (heard(client, RubblePayload.TYPE, middle, blocks, Studio.crushes(blocks))) {
			Studio.get().crush(client, payload, middle);
		}
		Rubble.get().scatter(client, payload);
	}

	private static double far(Minecraft client, Vec3 at) {
		return client.gameRenderer.getMainCamera().position().distanceTo(at);
	}

	/** Слышно ли это: далёкое не слышно совсем, а такое же, как только что, — не сразу. {@code force} — сила звука там, где он родился. */
	private boolean heard(Minecraft client, Object kind, Vec3 at, double force, double range) {
		double far = Math.max(far(client, at), CLOSE), here = force / (far * far);
		if (far > range || here <= deaf.getOrDefault(kind, 0.0)) {
			return false;
		}
		deaf.put(kind, here * DEAFENS);
		return true;
	}

	private double now(Minecraft client) {
		return time + client.getDeltaTracker().getGameTimeDeltaPartialTick(true);
	}

	/** Как сильно сейчас трясёт, от 0 до 1. Это размах качки: сам наклон в каждый миг свой. */
	public double force() {
		double now = now(Minecraft.getInstance()), all = 0;
		for (Shake shake : shakes) {
			all += Mth.square(shake.strength((now - shake.start) / 20));
		}
		return Math.min(Math.sqrt(all), 1);
	}

	/** Поворачивает взгляд так, как его сейчас трясёт. */
	public void turn(PoseStack stack) {
		Minecraft client = Minecraft.getInstance();
		double part = client.options.damageTiltStrength().get() * Tuning.SHAKE.get(), all = 0, pitch = 0, roll = 0, yaw = 0;
		if (shakes.isEmpty() || part == 0) {
			return;
		}
		double now = now(client);
		for (Shake shake : shakes) {
			double seconds = (now - shake.start) / 20, strength = shake.strength(seconds);
			all += strength * strength;
			pitch += strength * shake.sway(seconds, 0);
			roll += strength * shake.sway(seconds, 1);
			yaw += strength * shake.sway(seconds, 2);
		}
		// сколько бы ударов ни сошлось, сильнее одного самого сильного не тряхнёт
		part /= Math.max(Math.sqrt(all), 1);
		stack.mulPose(Axis.XP.rotationDegrees((float) (pitch * PITCH * part)));
		stack.mulPose(Axis.YP.rotationDegrees((float) (yaw * YAW * part)));
		stack.mulPose(Axis.ZP.rotationDegrees((float) (roll * ROLL * part)));
	}
}
