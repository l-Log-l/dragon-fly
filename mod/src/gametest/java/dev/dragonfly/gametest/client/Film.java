package dev.dragonfly.gametest.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.ToDoubleFunction;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/** Снимает по нескольку кадров за тик: быстрое движение иначе не разглядеть. */
final class Film {
	/** @param time что показывали часы, когда он был нарисован */
	record Shot(Path file, double time) {
	}

	/** Кадр в этой доле тика. */
	private record Moment(float part) implements DeltaTracker {
		@Override
		public float getGameTimeDeltaTicks() {
			return part;
		}

		@Override
		public float getGameTimeDeltaPartialTick(boolean ignoreFrozenGame) {
			return part;
		}

		@Override
		public float getRealtimeDeltaTicks() {
			return part;
		}
	}

	private final ClientGameTestContext context;
	private final Path folder;
	private final String name;
	private final ToDoubleFunction<Minecraft> clock;
	private final List<CompletableFuture<Shot>> shots = new ArrayList<>();

	/** @param name с чего начинаются имена кадров; за ним идёт номер */
	Film(ClientGameTestContext context, String name, ToDoubleFunction<Minecraft> clock) {
		this.context = context;
		this.name = name;
		this.clock = clock;
		folder = FabricLoader.getInstance().getGameDir().resolve("film");
	}

	/** Снимает этот тик и ждёт следующего. */
	void tick(int frames) {
		context.runOnClient(client -> {
			folder.toFile().mkdirs();
			for (int i = 1; i <= frames; i++) {
				Path file = folder.resolve("%s-%03d.png".formatted(name, shots.size()));
				CompletableFuture<Shot> shot = new CompletableFuture<>();
				shots.add(shot);
				client.gameRenderer.render(new Moment((float) i / frames), true);
				double time = clock.applyAsDouble(client);
				Screenshot.takeScreenshot(client.getMainRenderTarget(), image -> {
					try (image) {
						image.writeToFile(file);
						shot.complete(new Shot(file, time));
					} catch (IOException problem) {
						shot.completeExceptionally(problem);
					}
				});
			}
		});
		context.waitTick();
	}

	/** Все кадры по порядку, когда они уже на диске. */
	List<Shot> develop() {
		while (!shots.stream().allMatch(CompletableFuture::isDone)) {
			context.waitTick();
		}
		return shots.stream().map(CompletableFuture::join).toList();
	}
}
