package dev.dragonfly.bench.client;

import dev.dragonfly.bench.Bench;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;

/**
 * Снимает сцены на видео — по ролику на сцену, в настоящем времени — или записывает, когда был готов каждый кадр: отсюда FPS и фризы.
 * Сцены ставит сервер внутри этой же игры.
 */
public final class BenchClient implements ClientModInitializer {
	private static final String FFMPEG = System.getProperty("bench.film", "");
	/** Время каждого кадра: места хватит на десять минут при тысяче кадров в секунду. */
	private static final long[] SHOWN = new long[Boolean.getBoolean("bench.frames") ? 600_000 : 0];
	private static int shown;
	private static Recorder recorder;
	private static String filmed;

	@Override
	public void onInitializeClient() {
		Bench.players = 1;
		Bench.finish = server -> Minecraft.getInstance().execute(() -> {
			if (SHOWN.length > 0) {
				write();
			}
			Minecraft.getInstance().stop();
		});
	}

	private static void write() {
		try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Bench.out().resolve("frames.bin")), 1 << 16))) {
			for (int i = 0; i < shown; i++) {
				out.writeLong(SHOWN[i]);
			}
		} catch (IOException refused) {
			throw new UncheckedIOException(refused);
		}
	}

	/** Кадр мира готов и ещё не показан. */
	public static void frame() {
		if (shown < SHOWN.length) {
			SHOWN[shown++] = System.nanoTime();
		}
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
