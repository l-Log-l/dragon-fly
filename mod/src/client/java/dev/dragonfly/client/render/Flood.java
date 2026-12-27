package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.Later;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Rooms;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Вода в конструкции, какой её видно: поверхность в отсеках — ровная, как бы ни накренилась палуба, — и грани у стёкол, дверей и пробоин:
 * со стороны трюма и со стороны моря. Рисует их тот же проход, что и воду мира, её же текстурами и цветом.
 */
final class Flood implements AutoCloseable {
	/** Дальше этого граней за стёклами не разглядеть, блоков. */
	private static final double FAR = 64;
	/** Мельче этого — просто мокрый пол, блоков. */
	private static final double SHALLOW = 1 / 64.0;
	/** Ближе этого к полу и потолку поверхности не видно, блоков. */
	private static final double CLOSE = 1 / 256.0;
	/** На столько грань воды не доходит до стекла: иначе они мерцали бы. */
	private static final double GAP = 0.001;
	/** Наклон и уровень, которые отличаются меньше, на глаз одинаковы. */
	private static final double SAME = 1 / 4096.0;
	/** Раз в столько тиков проверяет, не сменилось ли море вокруг стоящей конструкции. */
	private static final int AGAIN = 10;
	/** Больше секций мира вокруг корпуса не проверяет, лава ли там. */
	private static final int WIDE = 4096;
	private static final Vec3 UP = new Vec3(0, 1, 0);

	private final ClientConstruct construct;
	private final Later<List<Panes.Pane>> panes = new Later<>("dragonfly_panes");
	/** Поверхности и грани у стёкол; {@code null} — рисовать пока нечего. */
	private @Nullable Sheet surfaces, sides;
	/** Меняется вместе со светом её клеток. */
	private int version;
	private boolean molten;
	private long asked = Long.MIN_VALUE;

	// пока собирается сетка
	private ClientLevel level;
	private Frame frame = Frame.ZERO;
	private Rooms rooms = Rooms.NONE;
	/** Куда в её осях смотрит вертикаль мира. */
	private Vec3 up = UP;
	private final Slice slice = new Slice();
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	/** Жидкость за бортом, которую нашли последней, и её поверхность: выше нуля конструкции по вертикали мира. */
	private Fluid sea = Fluids.EMPTY;
	private double tide;

	Flood(ClientConstruct construct) {
		this.construct = construct;
		level = (ClientLevel) construct.level();
	}

	/** Сменились её блоки. */
	void changed() {
		panes.changed();
	}

	/** Сменился корпус. */
	void refitted() {
		panes.wrong();
	}

	/** Собрано ли всё, что сменилось. */
	boolean fresh() {
		return construct.rooms().cells().isEmpty() || panes.fresh();
	}

	/** Сменился свет её клеток. */
	void relit() {
		version++;
	}

	/** Стоит ли корпус в лаве или другой непрозрачной жидкости. */
	boolean molten() {
		if (construct.rooms().cells().isEmpty()) {
			return false;
		}
		long now = level.getGameTime() / AGAIN;
		if (now != asked) {
			asked = now;
			molten = around(state -> ItemBlockRenderTypes.getRenderLayer(state) == ChunkSectionLayer.SOLID);
		}
		return molten;
	}

	private interface Kind {
		boolean fits(FluidState state);
	}

	/** Есть ли в секциях мира вокруг неё такая жидкость. */
	private boolean around(Kind kind) {
		AABB bounds = construct.bounds();
		int lowX = Mth.floor(bounds.minX) >> 4, lowY = Mth.floor(bounds.minY) >> 4, lowZ = Mth.floor(bounds.minZ) >> 4;
		int highX = Mth.floor(bounds.maxX) >> 4, highY = Mth.floor(bounds.maxY) >> 4, highZ = Mth.floor(bounds.maxZ) >> 4;
		if ((long) (highX - lowX + 1) * (highY - lowY + 1) * (highZ - lowZ + 1) > WIDE) {
			return false;
		}
		for (int x = lowX; x <= highX; x++) {
			for (int z = lowZ; z <= highZ; z++) {
				LevelChunk chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
				for (int y = Math.max(lowY, level.getMinSectionY()); chunk != null && y <= Math.min(highY, level.getMaxSectionY()); y++) {
					if (chunk.getSection(chunk.getSectionIndexFromSectionY(y)).maybeHas(state -> !state.getFluidState().isEmpty() && kind.fits(state.getFluidState()))) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/**
	 * Собирает всё, что стало другим.
	 *
	 * @param meshes   у кого лежат сетки конструкции
	 * @param distance квадрат расстояния от глаза до коробки конструкции
	 */
	void refresh(Meshes meshes, double distance) {
		rooms = construct.rooms();
		if (rooms.cells().isEmpty()) {
			close();
			return;
		}
		if (surfaces == null) {
			surfaces = meshes.sheet(construct.zero);
			sides = meshes.sheet(construct.zero);
		}
		panes.refresh(() -> new Panes(construct)::find);
		frame = construct.frame();
		up = frame.turnIn(UP);
		List<Rooms.Fill> fills = rooms.fills();

		List<Object> key = new ArrayList<>(List.of(rooms, version, Math.round(up.x / SAME), Math.round(up.y / SAME), Math.round(up.z / SAME)));
		for (Rooms.Fill fill : fills) {
			key.add(fill.room());
			key.add(fill.fluid());
			key.add(Math.round(fill.level() / SAME));
			key.add(tint(fill.fluid()));
		}
		if (surfaces.stale(key)) {
			fills.forEach(this::surface);
			surfaces.send();
		}
		List<Panes.Pane> found = panes.get();
		if (found == null || distance > FAR * FAR) {
			sides.close();
		} else if (sides.stale(List.of(found, rooms, version, frame, fills, level.getGameTime() / AGAIN))) {
			found.forEach(this::side);
			sides.send();
		}
	}

	List<Sheet> sheets() {
		return surfaces == null ? List.of() : List.of(surfaces, sides);
	}

	/** Поверхность жидкости над нулём конструкции, по вертикали мира. */
	private double top(Rooms.@Nullable Fill fill) {
		Rooms.Room room = fill == null ? null : rooms.room(fill.room());
		return room == null ? Double.NEGATIVE_INFINITY : up.dot(room.middle()) + fill.level();
	}

	/** Поверхность: горизонтальная плоскость мира рассекает клетки отсека. */
	private void surface(Rooms.Fill fill) {
		FluidRenderHandler look = look(fill.fluid());
		BoundingBox box = rooms.room(fill.room()).box();
		double top = top(fill);
		// столбцы клеток идут вдоль той оси, что ближе к вертикали: каждый плоскость пересекает в одной-двух клетках
		int axis = Math.abs(up.y) >= Math.max(Math.abs(up.x), Math.abs(up.z)) ? 1 : Math.abs(up.x) >= Math.abs(up.z) ? 0 : 2, one = (axis + 1) % 3, two = (axis + 2) % 3;
		double[] ups = {up.x, up.y, up.z};
		int[] low = {box.minX(), box.minY(), box.minZ()}, high = {box.maxX(), box.maxY(), box.maxZ()}, cell = new int[3];
		double[] corner = new double[3];
		double spread = (Math.abs(ups[one]) + Math.abs(ups[two])) / Math.abs(ups[axis]) / 2;
		TextureAtlasSprite sprite = look.getFluidSprites(level, null, fill.fluid().defaultFluidState())[0];
		int color = tint(fill.fluid());
		for (int i = low[one]; i <= high[one]; i++) {
			for (int j = low[two]; j <= high[two]; j++) {
				double middle = (top - ups[one] * (i + 0.5) - ups[two] * (j + 0.5)) / ups[axis];
				for (int k = Math.max(Mth.floor(middle - spread), low[axis]); k <= Math.min(Mth.floor(middle + spread), high[axis]); k++) {
					cell[axis] = k;
					cell[one] = i;
					cell[two] = j;
					if (rooms.at(cell[0], cell[1], cell[2]) != fill.room()) {
						continue;
					}
					slice.clear();
					for (int side = 0; side < 4; side++) {
						corner[one] = i + (side == 1 || side == 2 ? 1 : 0);
						corner[two] = j + (side >> 1);
						corner[axis] = (top - ups[one] * corner[one] - ups[two] * corner[two]) / ups[axis];
						slice.add(corner[0], corner[1], corner[2]);
					}
					// у самого пола и потолка грани мерцали бы вместе
					slice.cut(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0, k + 1 - (wall(cell, axis, 1) ? CLOSE : 0));
					slice.cut(axis == 0 ? -1 : 0, axis == 1 ? -1 : 0, axis == 2 ? -1 : 0, -k - (wall(cell, axis, -1) ? CLOSE : 0));
					if (slice.corners < 3) {
						continue;
					}
					Sheet.Batch batch = surfaces.batch(ItemBlockRenderTypes.getRenderLayer(fill.fluid().defaultFluidState()), cell[0], cell[1], cell[2]);
					paint(batch, sprite, cell, two, one, false, 1, up.scale(0.5), color, light(cell[0], cell[1], cell[2]), true);
				}
			}
		}
	}

	/** Стена ли в соседней клетке вдоль этой оси. */
	private boolean wall(int[] cell, int axis, int step) {
		return rooms.at(cell[0] + (axis == 0 ? step : 0), cell[1] + (axis == 1 ? step : 0), cell[2] + (axis == 2 ? step : 0)) == Rooms.WALL;
	}

	/** Грань воды у стекла, двери или пробоины. */
	private void side(Panes.Pane pane) {
		int place = rooms.at(pane.x(), pane.y(), pane.z());
		if (place == Rooms.WALL || pane.hole() && place == Rooms.OUT) {
			return; // корпус уже другой, а грани ещё от прежнего
		}
		Direction way = pane.way();
		int axis = way.getAxis().ordinal(), one = (axis + 1) % 3, two = (axis + 2) % 3;
		double[] ups = {up.x, up.y, up.z};
		int[] cell = {pane.x(), pane.y(), pane.z()};
		double x = pane.x() + 0.5 + way.getStepX() * 0.5, y = pane.y() + 0.5 + way.getStepY() * 0.5, z = pane.z() + 0.5 + way.getStepZ() * 0.5;
		double middle = up.x * x + up.y * y + up.z * z, half = (Math.abs(ups[one]) + Math.abs(ups[two])) / 2;

		// докуда вода с этой стороны грани и с той
		Rooms.Fill fill = rooms.fill(place);
		Fluid fluid = fill == null ? Fluids.EMPTY : fill.fluid();
		double top = top(fill), bottom = Double.NEGATIVE_INFINITY;
		if (place == Rooms.OUT || pane.hole()) {
			double shift = place == Rooms.OUT ? -0.25 : 0.25;
			sound(x + way.getStepX() * shift, y + way.getStepY() * shift, z + way.getStepZ() * shift, half);
			if (Math.abs(top - tide) < SHALLOW) {
				return;
			}
			bottom = Math.min(top, tide);
			if (tide > top) {
				top = tide;
				fluid = sea;
			}
		}
		if (middle - half >= top || middle + half <= bottom) {
			return;
		}

		boolean positive = way.getAxisDirection() == Direction.AxisDirection.POSITIVE;
		double[] corner = new double[3];
		corner[axis] = positive ? cell[axis] + 1 - GAP : cell[axis] + GAP;
		slice.clear();
		for (int side = 0; side < 4; side++) {
			// против часовой стрелки, если смотреть из-за стекла
			int turn = positive ? side : 3 - side;
			corner[one] = cell[one] + (turn == 1 || turn == 2 ? 1 : 0);
			corner[two] = cell[two] + (turn >> 1);
			slice.add(corner[0], corner[1], corner[2]);
		}
		if (middle + half > top) {
			slice.cut(up.x, up.y, up.z, top);
		}
		if (middle - half < bottom) {
			slice.cut(-up.x, -up.y, -up.z, -bottom);
		}
		if (slice.corners < 3) {
			return;
		}
		Vec3 out = frame.turnOut(way.getUnitVec3());
		float shade = (float) (out.x * out.x * level.getShade(Direction.EAST, true) + out.y * out.y * level.getShade(out.y > 0 ? Direction.UP : Direction.DOWN, true)
				+ out.z * out.z * level.getShade(Direction.SOUTH, true));
		TextureAtlasSprite[] sprites = look(fluid).getFluidSprites(level, null, fluid.defaultFluidState());
		Sheet.Batch batch = sides.batch(ItemBlockRenderTypes.getRenderLayer(fluid.defaultFluidState()), pane.x(), pane.y(), pane.z());
		int color = ARGB.scaleRGB(tint(fluid), shade), light = light(pane.x(), pane.y(), pane.z());
		Vec3 back = way.getUnitVec3().scale(-0.5);
		if (Math.abs(out.y) > 0.7) {
			paint(batch, sprites[0], cell, two, one, false, 1, back, color, light, !pane.glass());
		} else {
			// текстура течёт вниз по миру, как бы ни лежал корабль
			boolean glass = pane.glass() && sprites.length > 2;
			int down = Math.abs(ups[one]) > Math.abs(ups[two]) ? one : two;
			paint(batch, sprites[glass ? 2 : 1], cell, down == one ? two : one, down, ups[down] > 0, 0.5F, back, color, light, !glass);
		}
	}

	/** Находит жидкость за бортом у этого места корпуса: в столбце, где грань высотой в две {@code half}. */
	private void sound(double x, double y, double z, double half) {
		Vec3 at = frame.out(x, y, z);
		sea = Fluids.EMPTY;
		tide = Double.NEGATIVE_INFINITY;
		for (int cell = Mth.floor(at.y + half - GAP); cell >= Mth.floor(at.y - half) && sea == Fluids.EMPTY; cell--) {
			pos.set(Mth.floor(at.x), cell, Mth.floor(at.z));
			FluidState fluid = level.getFluidState(pos);
			if (!fluid.isEmpty()) {
				sea = fluid.getType();
				tide = cell + fluid.getHeight(level, pos) - frame.y;
			}
		}
	}

	/**
	 * Рисует вырезанный кусок одной клетки.
	 *
	 * @param right оси, вдоль которых идёт текстура: вправо и вниз
	 * @param turned вниз по текстуре — против второй оси
	 * @param size  какую часть текстуры занимает клетка
	 * @param both  видно ли его с обеих сторон
	 */
	private void paint(Sheet.Batch batch, TextureAtlasSprite sprite, int[] cell, int right, int down, boolean turned, float size, Vec3 normal, int color, int light, boolean both) {
		batch.sprites.add(sprite);
		for (int i = 1; i + 1 < slice.corners; i += 2) {
			int[] quad = {0, i, i + 1, Math.min(i + 2, slice.corners - 1)};
			for (int side = 0; side < (both ? 2 : 1); side++) {
				for (int j = 0; j < 4; j++) {
					int at = quad[side == 0 ? j : 3 - j] * 3;
					double u = slice.at[at + right] - cell[right], v = slice.at[at + down] - cell[down];
					batch.vertex(slice.at[at], slice.at[at + 1], slice.at[at + 2], sprite.getU((float) u * size), sprite.getV((float) (turned ? 1 - v : v) * size),
							(float) normal.x, (float) normal.y, (float) normal.z, color, light);
				}
			}
		}
	}

	private static FluidRenderHandler look(Fluid fluid) {
		FluidRenderHandler look = FluidRenderHandlerRegistry.INSTANCE.get(fluid);
		return look == null ? FluidRenderHandlerRegistry.INSTANCE.get(Fluids.WATER) : look;
	}

	/** Цвет этой жидкости там, где сейчас конструкция: у воды он зависит от биома. */
	private int tint(Fluid fluid) {
		return ARGB.opaque(look(fluid).getFluidColor(level, BlockPos.containing(construct.bounds().getCenter()), fluid.defaultFluidState()));
	}

	/** Как и у воды мира, светлее из двух: клетка и та, что над ней. */
	private int light(int x, int y, int z) {
		pos.setWithOffset(construct.zero, x, y, z);
		int here = LevelRenderer.getLightColor(level, pos), above = LevelRenderer.getLightColor(level, pos.move(Direction.UP));
		return LightTexture.pack(Math.max(LightTexture.block(here), LightTexture.block(above)), Math.max(LightTexture.sky(here), LightTexture.sky(above)));
	}

	@Override
	public void close() {
		if (surfaces != null) {
			surfaces.close();
			sides.close();
			surfaces = sides = null;
		}
	}
}
