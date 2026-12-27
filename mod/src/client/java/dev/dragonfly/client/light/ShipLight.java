package dev.dragonfly.client.light;

import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Собственный свет конструкции в её осях, от её нуля: что даёт клетке её лампа, сколько неба ей оставили её блоки и насколько клетка
 * открыта наружу. Кончается секцией дальше блоков: за это расстояние гаснет и лампа, и тень.
 *
 * <p>Готовый не меняется. Сменились блоки — {@link Spread} считает новый.
 */
public final class ShipLight {
	/** Что лежит в байтах клетки. Свет — 0–240, как у вершин игры. */
	static final int LAMP = 0, SKY = 1, OPEN = 2, KIND = 3;
	/** Байт на клетку и на страницу: секцию 16×16×16, порядок клеток y, z, x. */
	static final int CELL = 4, PAGE = 4096 * CELL;
	static final int FULL = 240;
	/**
	 * Род клетки. Непрозрачная — своего света у неё нет. Внутри корпуса не видно моря. А если под клеткой ещё и пол, то не видно и того, что
	 * выросло бы сквозь него: дом без пола стоит на настоящей траве.
	 */
	static final byte SOLID = (byte) 255, DRY = (byte) 128, FLOORED = (byte) 129;
	/** Род клетки мира вокруг: в ней жидкость; в ней ничего твёрдого — корпус проходит сквозь всё, что здесь нарисовано. Бывает и то и другое. */
	public static final byte FLUID = 1, SOFT = 2;
	/** На таком расстоянии от коробки блоков их тень сходит на нет. */
	static final double REACH = 15;

	/** Стоит ли она прямо: небо там же, где и во дворе. */
	final boolean upright;
	/** Первая секция и сколько их. */
	final int lowX, lowY, lowZ, sizeX, sizeY, sizeZ;
	/** Страницы в порядке y, z, x; {@code null} — чистое небо и ни одной лампы. */
	final byte @Nullable [][] pages;

	ShipLight(boolean upright, SectionPos low, int sizeX, int sizeY, int sizeZ, byte @Nullable [][] pages) {
		this.upright = upright;
		lowX = low.x();
		lowY = low.y();
		lowZ = low.z();
		this.sizeX = sizeX;
		this.sizeY = sizeY;
		this.sizeZ = sizeZ;
		this.pages = pages;
	}

	/** Номер страницы для этой секции; −1 — так далеко её света нет. */
	int index(int sectionX, int sectionY, int sectionZ) {
		int x = sectionX - lowX, y = sectionY - lowY, z = sectionZ - lowZ;
		return x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ ? -1 : (y * sizeZ + z) * sizeX + x;
	}

	/** Что в этой клетке: {@link #LAMP}, {@link #SKY}, {@link #OPEN}, {@link #KIND}. */
	int cell(int x, int y, int z, int what) {
		int index = index(x >> 4, y >> 4, z >> 4);
		byte[] page = index < 0 ? null : pages[index];
		if (page == null) {
			return what == SKY || what == OPEN ? FULL : 0;
		}
		return page[((y & 15) << 8 | (z & 15) << 4 | x & 15) * CELL + what] & 255;
	}

	/** Свет в точке: лампа, небо, открытость — среднее по восьми клеткам вокруг, кроме непрозрачных. Так же считает и шейдер. */
	void at(double x, double y, double z, float[] out) {
		double cornerX = x - 0.5, cornerY = y - 0.5, cornerZ = z - 0.5;
		int lowX = Mth.floor(cornerX), lowY = Mth.floor(cornerY), lowZ = Mth.floor(cornerZ);
		float partX = (float) (cornerX - lowX), partY = (float) (cornerY - lowY), partZ = (float) (cornerZ - lowZ);
		float lamp = 0, sky = 0, open = 0, all = 0;
		for (int i = 0; i < 8; i++) {
			int dx = i & 1, dy = i >> 1 & 1, dz = i >> 2;
			float much = (dx == 0 ? 1 - partX : partX) * (dy == 0 ? 1 - partY : partY) * (dz == 0 ? 1 - partZ : partZ);
			if (much > 0 && cell(lowX + dx, lowY + dy, lowZ + dz, KIND) != (SOLID & 255)) {
				lamp += much * cell(lowX + dx, lowY + dy, lowZ + dz, LAMP);
				sky += much * cell(lowX + dx, lowY + dy, lowZ + dz, SKY);
				open += much * cell(lowX + dx, lowY + dy, lowZ + dz, OPEN);
				all += much;
			}
		}
		out[LAMP] = all > 0 ? lamp / all : 0;
		out[SKY] = all > 0 ? sky / all : 0;
		out[OPEN] = all > 0 ? open / all : 0;
	}

	/** Насколько тень блоков из этой коробки здесь угасла: 0 — внутри коробки, 1 — тени уже нет. */
	static double fade(AABB box, double x, double y, double z) {
		double awayX = Math.max(Math.max(box.minX - x, x - box.maxX), 0);
		double awayY = Math.max(Math.max(box.minY - y, y - box.maxY), 0);
		double awayZ = Math.max(Math.max(box.minZ - z, z - box.maxZ), 0);
		return Math.min(Math.sqrt(awayX * awayX + awayY * awayY + awayZ * awayZ) / REACH, 1);
	}
}
