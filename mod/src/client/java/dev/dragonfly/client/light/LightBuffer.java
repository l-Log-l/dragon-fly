package dev.dragonfly.client.light;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

/**
 * Свет на видеокарте: страницы по 4096 клеток и таблицы, по которым шейдер находит нужную. Таблицы лежат в самом начале, поэтому
 * страницы 0 не бывает: в таблице это значит «нет».
 */
final class LightBuffer implements AutoCloseable {
	/** Сколько первых страниц занято таблицами. */
	private static final int TABLES = 16;
	private static final int START = 256, MOST = 8192;
	private static final int USAGE = GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_COPY_SRC;

	/** Сколько страниц можно: видеокарта обязана вместить только 16. */
	private final int most = Math.min(GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE) >> 12, MOST);
	private final ByteBuffer bytes = MemoryUtil.memCalloc(TABLES * ShipLight.PAGE);
	private GpuBuffer buffer = create(Math.min(START, most));
	private int next = TABLES;
	private final IntArrayList free = new IntArrayList();

	/** Таблицы этого кадра и то, что лежит на видеокарте. */
	private final int[] tables = new int[TABLES << 12], shown = new int[TABLES << 12];
	private int filled;

	LightBuffer() {
		if (works()) {
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(0, bytes.capacity()), bytes);
		}
	}

	private static GpuBuffer create(int pages) {
		return RenderSystem.getDevice().createBuffer(() -> "Dragon Fly light", USAGE, (long) pages * ShipLight.PAGE);
	}

	/** Хватает ли на видеокарте места. */
	boolean works() {
		return most >= START;
	}

	/** Новое место для страницы; 0 — больше нет. */
	int take() {
		if (!free.isEmpty()) {
			return free.popInt();
		}
		int room = (int) (buffer.size() / ShipLight.PAGE);
		if (next == room) {
			if (room == most) {
				return 0;
			}
			GpuBuffer wide = create(Math.min(room * 2, most));
			RenderSystem.getDevice().createCommandEncoder().copyToBuffer(buffer.slice(), wide.slice(0, buffer.size()));
			buffer.close();
			buffer = wide;
		}
		return next++;
	}

	void give(int slot) {
		if (slot != 0) {
			free.add(slot);
		}
	}

	void write(int slot, byte[] page) {
		bytes.clear();
		bytes.put(page).flip();
		RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice((long) slot * ShipLight.PAGE, ShipLight.PAGE), bytes);
	}

	// таблицы: каждый кадр их пишут заново, а на видеокарту идёт только то, что сменилось

	/** Место новой таблицы; −1 — не поместилась. */
	int table(int size) {
		if (filled + size > tables.length) {
			return -1;
		}
		filled += size;
		return filled - size;
	}

	/** Место новой таблицы, где пока одни нули; −1 — не поместилась. */
	int blank(int size) {
		int at = table(size);
		if (at >= 0) {
			Arrays.fill(tables, at, at + size, 0);
		}
		return at;
	}

	void entry(int at, int slot) {
		tables[at] = slot;
	}

	/** Всё записано: можно рисовать. */
	GpuBuffer show() {
		int from = Arrays.mismatch(tables, 0, filled, shown, 0, filled);
		if (from >= 0) {
			int to = filled;
			while (tables[to - 1] == shown[to - 1]) {
				to--;
			}
			bytes.clear();
			for (int i = from; i < to; i++) {
				bytes.put((byte) tables[i]).put((byte) (tables[i] >> 8)).put((byte) (tables[i] >> 16)).put((byte) (tables[i] >> 24));
			}
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(from * 4L, (to - from) * 4L), bytes.flip());
			System.arraycopy(tables, from, shown, from, to - from);
		}
		filled = 0;
		return buffer;
	}

	@Override
	public void close() {
		buffer.close();
		MemoryUtil.memFree(bytes);
	}
}
