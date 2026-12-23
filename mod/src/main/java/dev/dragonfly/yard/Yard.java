package dev.dragonfly.yard;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;

/**
 * Двор — полоса того же измерения сразу за краем мира. Блоки конструкций стоят здесь в обычных чанках, поэтому для игры и модов
 * это обычные блоки: тикают, хранят вещи, соединяются. Где конструкция на самом деле — знает её поза.
 *
 * <p>Двор поделён на места 4096×4096, по одному на конструкцию. Нуль места — середина региона (32×32 чанка), поэтому небольшая
 * конструкция занимает один файл на диске.
 */
public final class Yard {
	private static final int SHIFT = 12;
	private static final int FIRST_COLUMN = 7325;
	private static final int FIRST_ROW = -7324;

	/** Отсюда начинается двор по X; край мира — на 30 000 000. */
	public static final int START = FIRST_COLUMN << SHIFT;
	private static final int END = 1 << 25;
	private static final int COLUMNS = (END >> SHIFT) - FIRST_COLUMN;
	private static final int ROWS = -2 * FIRST_ROW;
	/** Сколько мест во дворе. */
	public static final int PLOTS = COLUMNS * ROWS;

	private static final int MIDDLE = (1 << SHIFT >> 1) + 256;
	/** Половина стороны места: дальше от нуля блоку не встать. */
	public static final int REACH = 1500;

	private Yard() {
	}

	public static boolean contains(double x) {
		return x >= START;
	}

	public static boolean contains(BlockPos pos) {
		return pos.getX() >= START;
	}

	public static boolean containsChunk(int chunkX) {
		return chunkX >= START >> 4;
	}

	/** Номер места, которому принадлежит столбец блоков; {@code -1} — это не двор. */
	public static int plot(int x, int z) {
		int column = (x >> SHIFT) - FIRST_COLUMN;
		int row = (z >> SHIFT) - FIRST_ROW;
		return column < 0 || row < 0 || row >= ROWS ? -1 : column * ROWS + row;
	}

	public static int plotOfChunk(int chunkX, int chunkZ) {
		return plot(chunkX << 4, chunkZ << 4);
	}

	/** Разными ли мерками меряются эти места: одно в мире, а другое во дворе или на разных местах двора. Разность их координат ничего не значит. */
	public static boolean apart(double x, double z, double toX, double toZ) {
		return (x >= START || toX >= START) && plot(Mth.floor(x), Mth.floor(z)) != plot(Mth.floor(toX), Mth.floor(toZ));
	}

	/** Блок, нижний угол которого — нуль конструкции на этом месте. По высоте он посередине мира. */
	public static BlockPos zero(int plot, int bottom, int height) {
		int x = (plot / ROWS + FIRST_COLUMN << SHIFT) + MIDDLE;
		int z = (plot % ROWS + FIRST_ROW << SHIFT) + MIDDLE;
		return new BlockPos(x, bottom + height / 2 & ~15, z);
	}
}
