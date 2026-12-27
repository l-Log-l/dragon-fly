package dev.dragonfly.client.light;

import dev.dragonfly.construct.Rooms;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.shapes.Shapes;
import org.jspecify.annotations.Nullable;

/**
 * Считает {@link ShipLight}. Правила — самой игры: клетка отнимает единицу или свою непрозрачность, плиты и ступени закрывают
 * грани, небо по чистому столбцу падает без потерь. Но вокруг конструкции здесь пусто, а не чанки двора, которых за её краем нет,
 * и «вверх» — та её сторона, что сейчас смотрит в небо.
 *
 * <p>Открытость считается так же, как небо, но со всех шести сторон сразу: в закрытую каюту не попадёт и свет факелов мира.
 */
final class Spread {
	/** Блоки одной секции; номер — от нуля конструкции. */
	record Blocks(SectionPos at, PalettedContainer<BlockState> states) {
	}

	private static final Direction[] WAYS = Direction.values();
	/** Шаг по клеткам страницы в каждую из шести сторон: вниз, вверх, север, юг, запад, восток. */
	private static final int[] STEP = {-256, 256, -16, 16, -1, 1};
	/** У края страницы с этой стороны такие биты номера клетки. */
	private static final int[] EDGE = {0xF00, 0xF00, 0xF0, 0xF0, 0xF, 0xF}, EDGE_AT = {0, 0xF00, 0, 0xF0, 0, 0xF};

	// что делает со светом состояние блока: непрозрачность, яркость, закрытые целиком и частично грани
	private static final int GLOW = 4, SOLID = 1 << 8, WHOLE = 9, PARTLY = 15, KNOWN = 1 << 31;
	/** По номеру состояния. Потоки могут сосчитать одно и то же дважды, и только. */
	private static volatile int[] kinds = new int[0];

	private final int count;
	private final SectionPos[] places;
	/** Блоки страницы и то, что они делают со светом; {@code null} — пусто. */
	private final @Nullable PalettedContainer<BlockState>[] states;
	private final int @Nullable [][] kind;
	/** Соседние страницы, по шесть на каждую; −1 — там уже чистое небо. */
	private final int[] neighbours;
	private final IntArrayList[] levels = new IntArrayList[16];

	/**
	 * Свет одного рода.
	 *
	 * @param full страницы, залитые им целиком. Почти всё вокруг конструкции такое, и обходить там каждую клетку незачем
	 */
	private record Field(byte[] cells, boolean[] full) {
		Field(int pages) {
			this(new byte[pages << 12], new boolean[pages]);
		}
	}

	/** Корпус изнутри, {@link Rooms#cells}, по страницам; {@code null} — здесь его нет. */
	private final char @Nullable [][] dry;

	@SuppressWarnings("unchecked")
	private Spread(List<Blocks> blocks, Long2ObjectMap<char[]> hull) {
		Long2IntLinkedOpenHashMap index = new Long2IntLinkedOpenHashMap();
		index.defaultReturnValue(-1);
		for (Blocks one : blocks) {
			index.putIfAbsent(one.at.asLong(), index.size());
		}
		for (Blocks one : blocks) {
			for (int i = 0; i < 27; i++) {
				index.putIfAbsent(SectionPos.asLong(one.at.x() + i % 3 - 1, one.at.y() + i / 9 - 1, one.at.z() + i / 3 % 3 - 1), index.size());
			}
		}
		for (long at : hull.keySet()) {
			index.putIfAbsent(at, index.size());
		}
		count = index.size();
		places = new SectionPos[count];
		neighbours = new int[count * 6];
		dry = new char[count][];
		index.forEach((at, page) -> {
			places[page] = SectionPos.of(at);
			dry[page] = hull.get((long) at);
			for (int way = 0; way < 6; way++) {
				neighbours[page * 6 + way] = index.get(SectionPos.offset(at, WAYS[way]));
			}
		});
		states = new PalettedContainer[count];
		kind = new int[count][];
		for (int page = 0; page < blocks.size(); page++) {
			states[page] = blocks.get(page).states;
			int[] here = kind[page] = new int[4096];
			for (int cell = 0; cell < 4096; cell++) {
				here[cell] = kind(states[page].get(cell & 15, cell >> 8, cell >> 4 & 15));
			}
		}
		Arrays.setAll(levels, level -> new IntArrayList());
	}

	/**
	 * @param blocks секции, где есть блоки, — свои копии
	 * @param hull   корпус изнутри, {@link Rooms#cells}
	 * @param up     сторона конструкции, которая смотрит в небо
	 */
	static ShipLight of(List<Blocks> blocks, Long2ObjectMap<char[]> hull, Direction up) {
		Spread spread = new Spread(blocks, hull);
		Field sky = new Field(spread.count), open = new Field(spread.count);
		byte[] lamp = new byte[spread.count << 12];
		spread.fall(sky, up.getOpposite());
		spread.spill(sky);
		for (Direction way : WAYS) {
			spread.fall(open, way);
		}
		spread.spill(open);
		boolean lamps = spread.shine(lamp);
		return spread.pack(up == Direction.UP, lamps, lamp, sky, open, spread.floored(up));
	}

	/** Клетки отсеков, под которыми пол. */
	private BitSet floored(Direction up) {
		BitSet floored = new BitSet(count << 12);
		for (int page = 0; page < count; page++) {
			for (int cell = page << 12; dry[page] != null && cell < page + 1 << 12; cell++) {
				int under = room(cell) < 0 ? -1 : step(cell, up.getOpposite().ordinal());
				if (under < 0 || room(under) != Rooms.WALL) {
					continue;
				}
				for (int next = cell; next >= 0 && room(next) >= 0; next = step(next, up.ordinal())) {
					floored.set(next);
				}
			}
		}
		return floored;
	}

	/** Что в этой клетке корпуса, см. {@link Rooms#at}. */
	private int room(int cell) {
		return Rooms.what(dry[cell >> 12], cell & 4095);
	}

	private static int kind(BlockState state) {
		int id = Block.BLOCK_STATE_REGISTRY.getId(state);
		int[] known = kinds;
		if (id >= known.length) {
			kinds = known = Arrays.copyOf(known, Math.max(Block.BLOCK_STATE_REGISTRY.size(), id + 1));
		}
		int kind = known[id];
		if (kind == 0) {
			kind = KNOWN | Math.min(state.getLightBlock(), 15) | Math.min(state.getLightEmission(), 15) << GLOW | (state.isSolidRender() ? SOLID : 0);
			for (int way = 0; way < 6; way++) {
				var face = LightEngine.getOcclusionShape(state, WAYS[way]);
				if (Shapes.faceShapeOccludes(face, Shapes.empty())) {
					kind |= 1 << WHOLE + way;
				} else if (!face.isEmpty()) {
					kind |= 1 << PARTLY + way;
				}
			}
			known[id] = kind;
		}
		return kind;
	}

	private int kind(int cell) {
		int[] here = kind[cell >> 12];
		return here == null ? KNOWN : here[cell & 4095];
	}

	/** Соседняя клетка; −1 — там чистое небо. */
	private int step(int cell, int way) {
		if ((cell & EDGE[way]) != EDGE_AT[way]) {
			return cell + STEP[way];
		}
		int page = neighbours[(cell >> 12) * 6 + way];
		return page < 0 ? -1 : (page << 12) + (cell & 4095) - 15 * STEP[way];
	}

	/** Не закрывают ли свету дорогу грани, которыми эти клетки соприкасаются. */
	private boolean passes(int from, int fromKind, int to, int toKind, int way) {
		int sides = fromKind >> WHOLE + way | toKind >> WHOLE + (way ^ 1);
		if ((sides & 1) != 0) {
			return false;
		}
		if ((fromKind >> PARTLY + way & toKind >> PARTLY + (way ^ 1) & 1) == 0) {
			return true;
		}
		return !Shapes.faceShapeOccludes(LightEngine.getOcclusionShape(state(from), WAYS[way]), LightEngine.getOcclusionShape(state(to), WAYS[way ^ 1]));
	}

	private BlockState state(int cell) {
		return states[cell >> 12].get(cell & 15, cell >> 8 & 15, cell >> 4 & 15);
	}

	/** Свет падает снаружи по прямой и не слабеет, пока не встретит блок. */
	private void fall(Field field, Direction direction) {
		int way = direction.ordinal(), step = STEP[way];
		// последняя светлая клетка каждого столбца; −1 — до сих пор было пусто
		int[] last = new int[256];
		boolean[] dark = new boolean[256];
		for (int first = 0; first < count; first++) {
			if (neighbours[first * 6 + (way ^ 1)] >= 0) {
				continue;
			}
			Arrays.fill(last, -1);
			Arrays.fill(dark, false);
			int bright = 256;
			for (int page = first; page >= 0 && bright > 0; page = neighbours[page * 6 + way]) {
				boolean empty = kind[page] == null;
				for (int column = 0; column < 256; column++) {
					int cell = (page << 12) + entry(column, way), from = last[column];
					for (int i = 0; i < (empty ? from < 0 ? 0 : 1 : 16) && !dark[column]; i++, cell += step) {
						int here = kind(cell);
						if ((here & 15) != 0 || !passes(from, from < 0 ? KNOWN : kind(from), cell, here, way)) {
							dark[column] = true;
							bright--;
							break;
						}
						field.cells[cell] = 15;
						from = cell;
					}
					last[column] = empty ? -1 : from;
				}
				if (empty) {
					flood(field, page, way, bright == 256 ? null : dark);
				}
			}
		}
	}

	/** Заливает светом пустую страницу, кроме столбцов, куда он уже не дошёл. */
	private static void flood(Field field, int page, int way, boolean @Nullable [] dark) {
		if (field.full[page]) {
			return;
		}
		if (dark == null) {
			Arrays.fill(field.cells, page << 12, page + 1 << 12, (byte) 15);
			field.full[page] = true;
			return;
		}
		for (int column = 0; column < 256; column++) {
			int cell = (page << 12) + entry(column, way);
			for (int i = 0; i < 16 && !dark[column]; i++, cell += STEP[way]) {
				field.cells[cell] = 15;
			}
		}
	}

	/** Клетка у края страницы, с которого по этому столбцу начинают падать. */
	private static int entry(int column, int way) {
		int low = column & 15, high = column >> 4;
		return EDGE_AT[way ^ 1] | switch (way >> 1) {
			case 0 -> high << 4 | low;
			case 1 -> high << 8 | low;
			default -> high << 8 | low << 4;
		};
	}

	/** Дальше свет затекает вбок, теряя по единице на клетку. */
	private void spill(Field field) {
		byte[] light = field.cells;
		for (int page = 0; page < count; page++) {
			if (field.full[page]) {
				edges(field, page);
				continue;
			}
			for (int cell = page << 12; cell < page + 1 << 12; cell++) {
				if (light[cell] != 15) {
					continue;
				}
				for (int way = 0; way < 6; way++) {
					int next = step(cell, way);
					if (next >= 0 && light[next] < 14) {
						levels[15].add(cell);
						break;
					}
				}
			}
		}
		spread(light);
	}

	/** Из залитой страницы свет затекает только в соседние, через общую грань. */
	private void edges(Field field, int page) {
		for (int way = 0; way < 6; way++) {
			int next = neighbours[page * 6 + way];
			for (int column = 0; next >= 0 && !field.full[next] && column < 256; column++) {
				int cell = (page << 12) + entry(column, way ^ 1);
				if (field.cells[step(cell, way)] < 14) {
					levels[15].add(cell);
				}
			}
		}
	}

	/** @return светится ли здесь хоть что-нибудь */
	private boolean shine(byte[] field) {
		boolean any = false;
		for (int page = 0; page < count; page++) {
			for (int cell = page << 12; kind[page] != null && cell < page + 1 << 12; cell++) {
				int glow = kind(cell) >> GLOW & 15;
				if (glow > 0) {
					field[cell] = (byte) glow;
					levels[glow].add(cell);
					any = true;
				}
			}
		}
		spread(field);
		return any;
	}

	private void spread(byte[] field) {
		for (int level = 15; level > 0; level--) {
			IntArrayList cells = levels[level];
			for (int i = 0; i < cells.size() && level > 1; i++) {
				int cell = cells.getInt(i);
				if (field[cell] != level) {
					continue; // с другой стороны сюда пришло больше
				}
				int here = kind(cell);
				for (int way = 0; way < 6; way++) {
					int next = step(cell, way);
					if (next < 0 || field[next] >= level - 1) {
						continue;
					}
					int there = kind(next), left = level - Math.max(there & 15, 1);
					if (left > field[next] && passes(cell, here, next, there, way)) {
						field[next] = (byte) left;
						levels[left].add(next);
					}
				}
			}
			cells.clear();
		}
	}

	private ShipLight pack(boolean upright, boolean lamps, byte[] lamp, Field skies, Field opens, BitSet floored) {
		byte[] sky = skies.cells, open = opens.cells;
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (SectionPos at : places) {
			lowX = Math.min(lowX, at.x());
			lowY = Math.min(lowY, at.y());
			lowZ = Math.min(lowZ, at.z());
			highX = Math.max(highX, at.x());
			highY = Math.max(highY, at.y());
			highZ = Math.max(highZ, at.z());
		}
		int sizeX = highX - lowX + 1, sizeY = highY - lowY + 1, sizeZ = highZ - lowZ + 1;
		byte[][] pages = new byte[sizeX * sizeY * sizeZ][];
		for (int page = 0; page < count; page++) {
			boolean plain = kind[page] == null && dry[page] == null, known = !lamps && skies.full[page] && opens.full[page];
			for (int cell = page << 12; plain && !known && cell < page + 1 << 12; cell++) {
				plain = lamp[cell] == 0 && sky[cell] == 15 && open[cell] == 15;
			}
			if (plain) {
				continue;
			}
			byte[] bytes = new byte[ShipLight.PAGE];
			for (int cell = 0; cell < 4096; cell++) {
				int from = (page << 12) + cell, to = cell * ShipLight.CELL;
				bytes[to + ShipLight.LAMP] = (byte) (lamp[from] << 4);
				bytes[to + ShipLight.SKY] = (byte) (sky[from] << 4);
				bytes[to + ShipLight.OPEN] = (byte) (open[from] << 4);
				int room = room(from);
				bytes[to + ShipLight.KIND] = (kind(from) & SOLID) != 0 ? ShipLight.SOLID : room == Rooms.OUT ? 0 : room == Rooms.WALL || floored.get(from) ? ShipLight.FLOORED : ShipLight.DRY;
			}
			SectionPos at = places[page];
			pages[((at.y() - lowY) * sizeZ + at.z() - lowZ) * sizeX + at.x() - lowX] = bytes;
		}
		return new ShipLight(upright, SectionPos.of(lowX, lowY, lowZ), sizeX, sizeY, sizeZ, pages);
	}
}
