package dev.dragonfly.bench.client;

import dev.dragonfly.bench.Bench;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;

/** Снимает сцены на видео: по ролику на сцену, в настоящем времени. Сцены ставит сервер внутри этой же игры. */
public final class BenchClient implements ClientModInitializer {
	private static final String FFMPEG = System.getProperty("bench.film", "");
	private static Recorder recorder;
	private static String filmed;

	@Override
	public void onInitializeClient() {
		Bench.players = 1;
		Bench.finish = server -> Minecraft.getInstance().execute(Minecraft.getInstance()::stop);
	}

	/** Кадр мира готов и ещё не показан. */
	public static void frame() {
		if (FFMPEG.isEmpty()) {
			return;
		}
		String showing = Bench.showing;
		if (filmed != null && !filmed.equals(showing)) {
			recorder.stop();
			filmed = null;
		}
		if (showing != null && filmed == null) {
			Path file = Bench.out().resolve(showing.replace(':', '-') + ".mp4");
			try {
				recorder = new Recorder(FFMPEG, file);
				// по этому времени ролик сводится с замером тиков
				Files.writeString(Path.of(file + ".start"), Long.toString(recorder.start));
			} catch (IOException refused) {
				throw new UncheckedIOException(refused);
			}
			filmed = showing;
		}
		if (filmed != null) {
			recorder.frame();
		}
	}
}
