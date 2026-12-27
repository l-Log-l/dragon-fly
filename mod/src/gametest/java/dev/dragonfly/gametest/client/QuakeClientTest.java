package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.Quakes;
import java.util.Comparator;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import org.joml.Quaternionf;

/** Тяжёлое падает рядом: грохот слышно, взгляд встряхивает, дальняя скала отвечает эхом. Лёгкое — просто стучит. */
public class QuakeClientTest implements FabricClientGameTest {
	/**
	 * Что игрок услышал, на сколько градусов повернуло его взгляд и как сильно трясло, от 0 до 1. Наклон в каждый миг свой, и на какой
	 * миг придётся тик — дело случая. Поэтому удары сравниваются по силе.
	 */
	private record Fall(int hit, Ear ear, double tilt, double force, int shook) {
		/** Сколько раз прозвучало такое. */
		int count(String name) {
			return ear.named(name).size();
		}

		/** Каким громким дошло самое громкое из них, дБ. */
		double loud(String name) {
			return ear.named(name).stream().mapToDouble(Ear.Sound::decibels).max().orElse(-100);
		}
	}

	private ClientGameTestContext context;
	private Boat boat;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("quake")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			boat = new Boat(context, game.getServer());
			boat.run("gamerule send_command_feedback false", "time set 6000", "gamemode creative @a", "tp @a 0.5 -60 14.5 180 4");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();

			Fall near = fall("quake-1-near", 0, 1, 40, "obsidian");
			check(near.count("soil.hit") > 0 && near.count("boom") > 0 && near.loud("hit") > -18 && near.loud("boom") > -18, "куб обсидиана рядом: %s", near.ear.sounds);
			check(near.count(".hit") <= 4, "удар не один: %s", near.ear.sounds);
			check(near.count("bits") > 0, "осколков не слышно: %s", near.ear.sounds);
			check(near.force > 0.25 && near.tilt > 0.1 && near.tilt < 2.5, "взгляд повернуло на %.2f° с силой %.2f", near.tilt, near.force);
			check(near.shook > 6 && near.shook < 60, "трясло %d тиков", near.shook);

			Fall light = fall("quake-2-light", 6, 0, 4, "oak_planks");
			check(light.tilt == 0 && light.count("soil.hit") > 0 && light.count("boom") == 0 && light.loud("hit") < near.loud("hit") - 6, "доска с четырёх блоков: %.2f° и %s", light.tilt, light.ear.sounds);

			// издалека слышно тише, и приходит звук не сразу. На сколько тише, зависит и от случая: громкость ударов чуть гуляет
			boat.run("tp @a 0.5 -60 60.5 180 0");
			context.waitTicks(10);
			Fall far = fall("quake-3-far", 0, 1, 60, "obsidian");
			check(far.count("boom") > 0 && far.loud("hit") < near.loud("hit") && far.force > 0 && far.force < near.force / 2, "издалека: сила %.2f, а рядом %.2f, и %s", far.force, near.force, far.ear.sounds);

			// ползунок «Наклон при уроне» на нуле: греметь гремит, а не трясёт. А слева теперь стоит скала
			boat.run("tp @a 0.5 -60 14.5 180 4", "fill -56 -60 -30 -55 -20 40 stone");
			context.runOnClient(client -> client.options.damageTiltStrength().set(0.0));
			context.waitTicks(40);
			Fall still = fall("quake-4-still", 0, 1, 40, "obsidian");
			check(still.count("boom") > 0 && still.tilt == 0, "при нуле: %.2f° и %s", still.tilt, still.ear.sounds);
			context.runOnClient(client -> client.options.damageTiltStrength().set(1.0));
			check(near.count("echo") == 0 && still.count("echo") > 0, "эхо: в поле %d, у скалы %d", near.count("echo"), still.count("echo"));
			Ear.Sound echo = still.ear.named("echo").stream().max(Comparator.comparingDouble(Ear.Sound::decibels)).orElseThrow(), itself = still.ear.named("boom").getFirst();
			// до скалы и обратно — сто с лишним блоков
			check(echo.side() < -0.8 && echo.tick() - itself.tick() >= 5 && echo.tick() - itself.tick() <= 9, "эхо пришло через %d тиков со стороны %.2f", echo.tick() - itself.tick(), echo.side());
			check(echo.decibels() < itself.decibels() - 3 && echo.decibels() > itself.decibels() - 35, "эхо %.0f дБ, а сам удар %.0f", echo.decibels(), itself.decibels());
		}
	}

	/** Роняет куб с такой высоты и смотрит две секунды после удара. {@code half} — половина его ребра без середины. */
	private Fall fall(String name, int x, int half, int height, String block) {
		String box = "%d %d %d %d %d %d".formatted(x - half, height - 60, -half, x + half, height - 60 + 2 * half, half);
		Ear ear = new Ear(context);
		boat.run("fill " + box + " " + block, "construct assemble " + box);
		double tilt = 0, force = 0;
		int hit = 0, shook = 0;
		// падать ему не дольше четырёх секунд
		for (int tick = 1; tick < 80 + 40 && (hit == 0 || tick < hit + 40); tick++) {
			context.waitTick();
			hit = hit == 0 && !ear.sounds.isEmpty() ? tick : hit;
			double now = context.computeOnClient(client -> {
				PoseStack stack = new PoseStack();
				Quakes.get().turn(stack);
				return Math.toDegrees(stack.last().pose().getNormalizedRotation(new Quaternionf()).angle());
			});
			now = Math.min(now, 360 - now);
			tilt = Math.max(tilt, now);
			force = Math.max(force, context.computeOnClient(client -> Quakes.get().force()));
			shook += now > 0.02 ? 1 : 0;
			if (hit != 0 && tick % 3 == hit % 3 && tick < hit + 16) {
				context.takeScreenshot(name + "-" + (char) ('a' + (tick - hit) / 3));
			}
		}
		ear.close();
		ear.write(FabricLoader.getInstance().getGameDir().resolve("debug/" + name + ".wav"));
		System.out.printf(Locale.ROOT, "ГРОХОТ %s: удар на тике %d, взгляд до %.2f°, сила %.3f, трясло %d тиков, осколки %d раз, слышно %s%n", name, hit, tilt, force, shook, ear.named("bits").size(),
				ear.sounds.stream().filter(sound -> !sound.name().contains("bits")).toList());
		check(hit > 0, "%s: ничего не услышал", name);
		return new Fall(hit, ear, tilt, force, shook);
	}
}
