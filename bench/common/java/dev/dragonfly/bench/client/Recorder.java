package dev.dragonfly.bench.client;

import dev.dragonfly.bench.Bench;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/**
 * Шестьдесят кадров в секунду по настоящим часам. Игра замерла — в ролике замер кадр: он повторяется, пока не придёт следующий.
 *
 * <p>Здесь только сам OpenGL: он один и тот же в обеих версиях игры. Что было привязано, возвращается на место.
 */
final class Recorder {
	private static final int RATE = 60;
	/** Через сколько снимков забирать готовый: за это время видеокарта его уже отдала. */
	private static final int DEPTH = 3;

	private record Shot(long number, byte[] pixels) {
	}

	private static final Shot LAST = new Shot(-1, null);

	final long start = System.nanoTime();
	private final int width, height;
	private final int[] buffers = new int[DEPTH];
	private final long[] numbers = new long[DEPTH];
	private final BlockingQueue<Shot> ready = new ArrayBlockingQueue<>(12);
	private final BlockingQueue<byte[]> free = new ArrayBlockingQueue<>(16);
	private final Process encoder;
	private final Thread writer;
	private long next, taken;
	private int missed;

	Recorder(String ffmpeg, Path file) throws IOException {
		width = Minecraft.getInstance().getMainRenderTarget().width;
		height = Minecraft.getInstance().getMainRenderTarget().height;
		encoder = new ProcessBuilder(ffmpeg, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "bgra", "-s", width + "x" + height, "-r", Integer.toString(RATE), "-i", "-",
				"-vf", "vflip", "-c:v", "h264_nvenc", "-preset", "p5", "-rc", "vbr", "-cq", "17", "-b:v", "0", "-pix_fmt", "yuv420p", file.toString())
				.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
		int before = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
		for (int i = 0; i < DEPTH; i++) {
			buffers[i] = GL15.glGenBuffers();
			GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffers[i]);
			GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, (long) width * height * 4, GL15.GL_STREAM_READ);
		}
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, before);
		writer = Thread.ofPlatform().daemon().name("bench-film").start(this::write);
	}

	void frame() {
		long number = (System.nanoTime() - start) * RATE / 1_000_000_000L;
		if (number < next) {
			return;
		}
		next = number + 1;
		int slot = (int) (taken % DEPTH);
		int pack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
		int row = GL11.glGetInteger(GL12.GL_PACK_ROW_LENGTH);
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffers[slot]);
		if (taken >= DEPTH) {
			collect(slot);
		}
		GL11.glPixelStorei(GL12.GL_PACK_ROW_LENGTH, 0);
		Screen.bind();
		GL11.glReadPixels(0, 0, width, height, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, 0L);
		numbers[slot] = number;
		taken++;
		GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
		GL11.glPixelStorei(GL12.GL_PACK_ROW_LENGTH, row);
		GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
	}

	private void collect(int slot) {
		ByteBuffer data = GL15.glMapBuffer(GL21.GL_PIXEL_PACK_BUFFER, GL15.GL_READ_ONLY);
		if (data == null) {
			missed++;
			return;
		}
		byte[] pixels = free.poll();
		if (pixels == null) {
			pixels = new byte[width * height * 4];
		}
		data.get(pixels);
		GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
		if (!ready.offer(new Shot(numbers[slot], pixels))) {
			missed++;
			free.offer(pixels);
		}
	}

	private void write() {
		byte[] shown = null;
		long written = 0;
		try (OutputStream out = encoder.getOutputStream()) {
			for (Shot shot = ready.take(); shot != LAST; shot = ready.take()) {
				for (; shown != null && written < shot.number; written++) {
					out.write(shown);
				}
				if (shown != null) {
					free.offer(shown);
				}
				shown = shot.pixels;
				out.write(shown);
				written = shot.number + 1;
			}
		} catch (IOException | InterruptedException failed) {
			Bench.LOG.error("съёмка прервалась", failed);
		}
	}

	void stop() {
		try {
			ready.put(LAST);
			writer.join(20_000);
			encoder.waitFor(60, TimeUnit.SECONDS);
		} catch (InterruptedException stopped) {
			Thread.currentThread().interrupt();
		}
		for (int buffer : buffers) {
			GL15.glDeleteBuffers(buffer);
		}
		Bench.LOG.info("снято кадров {}, пропущено {}", taken, missed);
	}
}
