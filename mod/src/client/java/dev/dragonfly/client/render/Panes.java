package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.construct.Rooms;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;

/**
 * Находит в корпусе грани, у которых кончается вода и сквозь которые её видно: у стёкол, дверей и пробоин. У игры грань воды рисует
 * блок воды, а здесь его нет ни в отсеке, ни — для корабля — в море.
 */
final class Panes {
	/** Больше граней не ищем: такой корабль — сплошной аквариум, и каждая из них считалась бы в каждом кадре. */
	private static final int MOST = 1 << 16;
	private static final Direction[] WAYS = Direction.values();
	/** Шаг по клеткам секции в каждую из шести сторон: вниз, вверх, север, юг, запад, восток. */
	private static final int[] STEP = {-256, 256, -16, 16, -1, 1};
	/** У края секции с этой стороны такие биты номера клетки. */
	private static final int[] EDGE = {0xF00, 0xF00, 0xF0, 0xF0, 0xF, 0xF}, EDGE_AT = {0, 0xF00, 0, 0xF0, 0, 0xF};

	/**
	 * Грань клетки, в которой может быть вода.
	 *
	 * @param x,y,z клетка, от нуля конструкции
	 * @param way   в какую сторону от неё грань
	 * @param room  чья в клетке вода: номер отсека или {@link Rooms#OUT} — та, что за бортом
	 * @param glass за гранью стекло или листва: через них игра рисует воду иначе
	 * @param hole  за гранью не стена, а мир за бортом: здесь пробоина или открытый верх
	 */
	record Pane(int x, int y, int z, Direction way, int room, boolean glass, boolean hole) {
	}

	private final Long2ObjectMap<char[]> cells;
	private final Long2ObjectOpenHashMap<PalettedContainer<BlockState>> blocks = new Long2ObjectOpenHashMap<>();
	private final List<Pane> found = new ArrayList<>();

	/** Копирует всё нужное, чтобы искать в фоне. */
	Panes(ClientConstruct construct) {
		cells = construct.rooms().cells();
		int zeroX = SectionPos.blockToSectionCoord(construct.zero.getX()), zeroY = SectionPos.blockToSectionCoord(construct.zero.getY()), zeroZ = SectionPos.blockToSectionCoord(construct.zero.getZ());
		for (long at : cells.keySet()) {
			LevelChunk chunk = construct.chunk(SectionPos.x(at) + zeroX, SectionPos.z(at) + zeroZ);
			int index = chunk == null ? -1 : chunk.getSectionIndexFromSectionY(SectionPos.y(at) + zeroY);
			if (index >= 0 && index < chunk.getSectionsCount()) {
				blocks.put(at, chunk.getSection(index).getStates().copy());
			}
		}
	}

	List<Pane> find() {
		for (Long2ObjectMap.Entry<char[]> entry : Long2ObjectMaps.fastIterable(cells)) {
			long at = entry.getLongKey();
			char[] section = entry.getValue();
			char[][] beside = new char[6][];
			for (int way = 0; way < 6; way++) {
				beside[way] = cells.get(SectionPos.offset(at, WAYS[way]));
			}
			for (int cell = 0; cell < Rooms.CELLS && found.size() < MOST; cell++) {
				int here = Rooms.what(section, cell);
				BlockState wall = here == Rooms.WALL ? clear(at, cell) : null;
				if (here == Rooms.OUT || here == Rooms.WALL && wall == null) {
					continue;
				}
				for (int way = 0; way < 6; way++) {
					boolean inside = (cell & EDGE[way]) != EDGE_AT[way];
					int next = inside ? cell + STEP[way] : cell - 15 * STEP[way];
					int there = Rooms.what(inside ? section : beside[way], next);
					if (wall != null) {
						if (there == Rooms.OUT) {
							add(at, cell, WAYS[way], WAYS[way].getOpposite(), Rooms.OUT, wall, false);
						}
					} else if (there == Rooms.OUT) {
						add(at, cell, null, WAYS[way], here, null, true);
					} else if (there == Rooms.WALL) {
						BlockState other = clear(inside ? at : SectionPos.offset(at, WAYS[way]), next);
						if (other != null) {
							add(at, cell, null, WAYS[way], here, other, false);
						}
					}
				}
			}
		}
		return List.copyOf(found);
	}

	/** Блок этой стены, если сквозь него или мимо него видно. */
	private @Nullable BlockState clear(long section, int cell) {
		PalettedContainer<BlockState> states = blocks.get(section);
		BlockState state = states == null ? null : states.get(cell & 15, cell >> 8, cell >> 4 & 15);
		return state == null || state.isSolidRender() ? null : state;
	}

	/** @param shift на сколько вода от этой клетки: {@code null} — в ней самой */
	private void add(long section, int cell, @Nullable Direction shift, Direction way, int room, @Nullable BlockState wall, boolean hole) {
		int x = (SectionPos.x(section) << 4) + (cell & 15), y = (SectionPos.y(section) << 4) + (cell >> 8), z = (SectionPos.z(section) << 4) + (cell >> 4 & 15);
		if (shift != null) {
			x += shift.getStepX();
			y += shift.getStepY();
			z += shift.getStepZ();
		}
		found.add(new Pane(x, y, z, way, room, wall != null && FluidRenderHandlerRegistry.INSTANCE.isBlockTransparent(wall.getBlock()), hole));
	}
}
