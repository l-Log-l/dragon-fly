package dev.dragonfly.bench;

import java.util.Random;
import java.util.function.Consumer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Сцена. Одна и та же для обоих модов: те же блоки, места, скорости и порядок.
 *
 * @param ticks сколько смотреть после сборки
 * @param view откуда снимать: x y z поворот наклон
 * @param rate сколько тиков в секунду идёт на съёмке: 20 — как в жизни, меньше — замедленно
 */
record Stage(String name, int ticks, String view, int rate, Consumer<Arena> build) {
	private static final Block[] PAINT = {Blocks.RED_CONCRETE, Blocks.ORANGE_CONCRETE, Blocks.YELLOW_CONCRETE, Blocks.LIME_CONCRETE, Blocks.LIGHT_BLUE_CONCRETE,
			Blocks.BLUE_CONCRETE, Blocks.PURPLE_CONCRETE, Blocks.WHITE_CONCRETE};
	/** Тяжёлое вперемешку с лёгким. */
	private static final Block[] MIXED = {Blocks.IRON_BLOCK, Blocks.WHITE_WOOL};
	private static final int GROUND = Arena.GROUND;

	/** «pile:200» — название и число. */
	static Stage parse(String text) {
		String[] parts = text.trim().split(":");
		int size = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
		return switch (parts[0]) {
			case "empty" -> new Stage(text, 80, "27 -36 27 135 24", 20, arena -> { });
			case "warm" -> new Stage(text, 160, "27 -36 27 135 24", 20, arena -> pile(arena, 60, PAINT));
			case "pile" -> new Stage(text, 300, size > 400 ? "42 -28 42 135 20" : "27 -36 27 135 24", 20, arena -> pile(arena, size, PAINT));
			case "mix" -> new Stage(text, 300, "27 -36 27 135 24", 20, arena -> pile(arena, size, MIXED));
			case "tower" -> new Stage(text, 400, "36 -45 0 90 0", 20, arena -> tower(arena, size));
			case "press" -> new Stage(text, 200, "8 -56 8 135 14", 20, Stage::press);
			case "cube" -> new Stage(text, 200, "50 -34 50 135 14", 20, arena -> cube(arena, size));
			case "shot" -> new Stage(text, 60, "72 -44 0 90 9", 4, Stage::shot);
			default -> throw new IllegalArgumentException("нет такой сцены: " + text);
		};
	}

	/** Ящики 3×3×3 сыплются в стеклянный загон слоями по 36, каждый со своей скоростью и вращением. */
	private static void pile(Arena arena, int count, Block[] paint) {
		int side = 16;
		for (int i = -side; i <= side; i++) {
			for (int y = 0; y < 18; y++) {
				arena.set(i, GROUND + y, -side, Blocks.GLASS);
				arena.set(i, GROUND + y, side, Blocks.GLASS);
				arena.set(-side, GROUND + y, i, Blocks.GLASS);
				arena.set(side, GROUND + y, i, Blocks.GLASS);
			}
		}
		Random random = new Random(7);
		for (int i = 0; i < count; i++) {
			arena.crate(-14 + i % 6 * 5, GROUND + 6 + i / 36 * 4, -14 + i / 6 % 6 * 5, 3, 3, 3, paint[random.nextInt(paint.length)], any(random, 4), any(random, 2));
		}
	}

	private static Vec3 any(Random random, double most) {
		return new Vec3(random.nextDouble(-most, most), random.nextDouble(-most, most), random.nextDouble(-most, most));
	}

	/** Ящики 3×3×3 стоят друг на друге. Правильный ответ один: башня стоит. */
	private static void tower(Arena arena, int count) {
		for (int i = 0; i < count; i++) {
			arena.crate(-1, GROUND + 3 * i, -1, 3, 3, 3, PAINT[i % PAINT.length], Vec3.ZERO, Vec3.ZERO);
		}
	}

	/** Железная плита на четырёх кусках шерсти: лёгкое держит тяжёлое. Правильный ответ: плита лежит, где положили. */
	private static void press(Arena arena) {
		for (int corner = 0; corner < 4; corner++) {
			int x = corner % 2 * 6 - 3, z = corner / 2 * 6 - 3;
			arena.crate(x, GROUND, z, 1, 1, 1, Blocks.WHITE_WOOL, Vec3.ZERO, Vec3.ZERO);
		}
		arena.crate(-3, GROUND + 1, -3, 7, 3, 7, Blocks.IRON_BLOCK, Vec3.ZERO, Vec3.ZERO);
	}

	/** Сплошной куб падает с десяти блоков: чего стоит собрать и двигать одну большую вещь. */
	private static void cube(Arena arena, int size) {
		arena.crate(-size / 2, GROUND + 10, -size / 2, size, size, size, Blocks.LIGHT_BLUE_CONCRETE, Vec3.ZERO, Vec3.ZERO);
	}

	/** Железные ящики летят в стену толщиной в один блок: 50, 100, 200 и 400 блоков в секунду. Правильный ответ: стена держит. */
	private static void shot(Arena arena) {
		int speed = 50;
		for (int lane = 0; lane < 4; lane++, speed *= 2) {
			int z = -30 + 20 * lane;
			for (int y = 0; y < 12; y++) {
				for (int side = -6; side <= 6; side++) {
					arena.set(20, GROUND + y, z + side, Blocks.OBSIDIAN);
				}
			}
			arena.crate(-20, GROUND + 5, z - 1, 3, 3, 3, Blocks.IRON_BLOCK, new Vec3(speed, 0, 0), Vec3.ZERO);
		}
	}
}
