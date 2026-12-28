package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.Tuning;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.rubble.Rubble;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.construct.Tremor;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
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
	/** Тот, кто летит, чувствует только воздух. */
	private static final double ALOFT = 0.5;
	/** Удар заглушает следующие. Вдвое сильнее его слышно сразу, такой же — через три тика, вдесятеро слабее — через полсекунды с лишним. */
	private static final double DEAFENS = 2, RECOVERS = 0.8;
	/** Ближе стольких блоков громче уже не становится. */
	private static final double CLOSE = 3;

	/** Весть об ударе, который на экране ещё не случился. */
	private record Told(int step, Runnable act) {
	}

	private final List<Told> told = new ArrayList<>();
	private final Shake.Shakes shakes = new Shake.Shakes();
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
		shakes.settle(time);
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
		Rubble.of(client.level).strike(payload, tremor, first);
		double force = tremor.felt(player.position().distanceTo(payload.at())) * (player.onGround() || player.isPassenger() ? 1 : ALOFT);
		if (force > 1e-3 && !player.isSpectator()) {
			shakes.add(Shake.of(tremor, time + far(client, payload.at()) / SPEED, force, client.level.getRandom()));
		}
	}

	/** Рядом что-то рассыпалось. */
	void scatter(Minecraft client, RubblePayload payload) {
		if (client.level == null || client.player == null || payload.pieces().isEmpty()) {
			return;
		}
		Vec3 middle = Vec3.ZERO;
		for (RubblePayload.Piece piece : payload.pieces()) {
			Vec3 at = Vec3.atCenterOf(piece.pos());
			ClientConstruct whose = ClientConstructs.of(client.level).whose(at.x, at.z);
			middle = middle.add((whose == null ? at : whose.toWorld(at)).scale(1.0 / payload.pieces().size()));
		}
		int blocks = payload.pieces().size() * payload.each();
		if (heard(client, RubblePayload.TYPE, middle, blocks, Studio.crushes(blocks))) {
			Studio.get().crush(client, payload, middle);
		}
		Rubble.of(client.level).scatter(payload);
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
		return shakes.force(now(Minecraft.getInstance()));
	}

	/** Поворачивает взгляд так, как его сейчас трясёт. */
	public void turn(PoseStack stack) {
		Minecraft client = Minecraft.getInstance();
		shakes.turn(stack, now(client), client.options.damageTiltStrength().get() * Tuning.SHAKE.get());
	}
}
