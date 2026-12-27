package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Небо над кораблём и под ним. Крыша каюты укрывает от дождя и солнца, как потолок дома, а на палубу падает то же, что и на землю под
 * ней. Мир о блоках корабля не знает, корабль — о мире, поэтому каждый вопрос о небе задаётся обоим.
 */
public final class Sky {
	/** Наклон палубы, с которого снег на ней уже не лежит: косинус. */
	private static final double STEEP = 0.7;
	/** Дальше лампа не светит, блоков. */
	private static final int LAMP = 14;
	/** Столько неба видно под открытым небом и сколько — самое большее — под крышей. */
	private static final int OPEN = 15, SHADE = 14;
	private static final double NUDGE = 1e-3;
	private static final Vec3 UP = new Vec3(0, 1, 0);
	/** Где в клетке мира искать место, не занятое кораблём, если середина занята: сначала повыше, потом по углам. */
	private static final Vec3[] ASIDE = {
			new Vec3(0, 0.45, 0),
			new Vec3(-0.35, 0.45, -0.35), new Vec3(0.35, 0.45, -0.35), new Vec3(-0.35, 0.45, 0.35), new Vec3(0.35, 0.45, 0.35),
			new Vec3(-0.35, 0, -0.35), new Vec3(0.35, 0, -0.35), new Vec3(-0.35, 0, 0.35), new Vec3(0.35, 0, 0.35)};

	private enum Cover {
		OPEN,
		ROOFED,
		/** Точка внутри блока, о котором спрашивают. */
		INSIDE
	}

	/**
	 * Место, куда на корабль падает дождь.
	 *
	 * @param height верх клетки, в которую он упал: выше неё сухо только под крышей
	 * @param touch  докуда долетит капля: у ступеньки и плиты это ниже
	 */
	public record Roof(Construct ship, BlockState state, double x, double z, double height, double touch) {
		/** Клетка мира, которая уже над крышей. */
		public BlockPos above() {
			return BlockPos.containing(x, height + 0.5, z);
		}
	}

	private Sky() {
	}

	private static List<? extends Construct> near(Level level, double x, double z) {
		return Constructs.of(level).over(x, z);
	}

	private static boolean stands(Construct ship, double x, double z) {
		AABB bounds = ship.bounds();
		return x >= bounds.minX && x <= bounds.maxX && z >= bounds.minZ && z <= bounds.maxZ;
	}

	/** Что в этой точке мира внутри корабля: номер отсека, {@link Rooms#WALL} или {@link Rooms#OUT}. */
	private static int place(Construct ship, double x, double y, double z) {
		Vec3 local = ship.frame().in(x, y, z);
		return ship.rooms().at(Mth.floor(local.x), Mth.floor(local.y), Mth.floor(local.z));
	}

	// куда падает дождь

	/** Есть ли над этим столбцом мира хоть что-то от кораблей. */
	public static boolean ships(Level level, int x, int z) {
		List<? extends Construct> near = near(level, x, z);
		for (int i = 0; i < near.size(); i++) {
			AABB bounds = near.get(i).bounds();
			if (x + 1 > bounds.minX && x < bounds.maxX && z + 1 > bounds.minZ && z < bounds.maxZ) {
				return true;
			}
		}
		return false;
	}

	/** Вытеснил ли корабль это море: он стоит в нём трюмом, и дождь здесь льёт ниже {@code ground}. */
	public static boolean drained(Level level, double x, double z, double ground) {
		List<? extends Construct> ships = near(level, x, z);
		for (int i = 0; i < ships.size(); i++) {
			if (stands(ships.get(i), x, z) && place(ships.get(i), x, ground - NUDGE, z) != Rooms.OUT) {
				return true;
			}
		}
		return false;
	}

	/**
	 * На какой корабль падает дождь в этом месте мира. {@code null} — мимо кораблей: они ниже {@code ground} или в стороне.
	 *
	 * @param ground докуда он падал бы без кораблей. Если это море, а корабль стоит в нём открытым трюмом, место удара — ниже: на полу трюма
	 */
	public static @Nullable Roof roof(Level level, double x, double z, double ground) {
		List<? extends Construct> ships = near(level, x, z);
		if (ships.isEmpty()) {
			return null;
		}
		double low = drained(level, x, z, ground) ? Double.NEGATIVE_INFINITY : ground;
		Roof found = null;
		for (Construct ship : ships) {
			AABB bounds = ship.bounds();
			if (bounds.maxY <= low || !stands(ship, x, z)) {
				continue;
			}
			Ray plumb = Ray.plumb(ship, x, z);
			if (plumb.find(bounds.maxY + 1, Math.max(low, bounds.minY - 1), Ray.RAIN)) {
				low = plumb.at();
				found = new Roof(ship, plumb.state(), x, z, low, touch(level, plumb));
			}
			// у воды, натёкшей в трюм, блоков нет, а капли бьют и по ней
			for (Rooms.Fill fill : ship.rooms().fills()) {
				double surface = ship.surface(fill);
				if (surface > low && place(ship, x, surface - NUDGE, z) == fill.room()) {
					low = surface;
					found = new Roof(ship, fill.fluid().defaultFluidState().createLegacyBlock(), x, z, surface, surface);
				}
			}
		}
		return found;
	}

	private static double touch(Level level, Ray plumb) {
		FluidState fluid = plumb.state().getFluidState();
		double touch = plumb.touch(plumb.state().getCollisionShape(level, plumb.yard()));
		return fluid.isEmpty() ? touch : Math.max(touch, plumb.touch(fluid.getShape(level, plumb.yard())));
	}

	// что над головой

	private static Cover over(Level level, double x, double y, double z, Ray.Stop stop) {
		for (Construct ship : near(level, x, z)) {
			AABB bounds = ship.bounds();
			if (bounds.maxY <= y || !stands(ship, x, z)) {
				continue;
			}
			Ray plumb = Ray.plumb(ship, x, z);
			if (plumb.find(y, bounds.maxY + 1, stop)) {
				return plumb.stuck() ? Cover.INSIDE : Cover.ROOFED;
			}
			for (Rooms.Fill fill : ship.rooms().fills()) {
				double surface = ship.surface(fill);
				if (surface > y && place(ship, x, surface - NUDGE, z) == fill.room()) {
					return Cover.ROOFED;
				}
			}
		}
		return Cover.OPEN;
	}

	/** Закрывает ли эту клетку мира крыша корабля. */
	private static boolean roofed(Level level, BlockPos pos, Ray.Stop stop) {
		if (near(level, pos.getX(), pos.getZ()).isEmpty()) {
			return false;
		}
		Vec3 middle = Vec3.atCenterOf(pos);
		Cover cover = over(level, middle.x, middle.y, middle.z, stop);
		if (cover != Cover.INSIDE) {
			return cover == Cover.ROOFED;
		}
		// середину занял борт или палуба. Клетка мира накрыла и место рядом с ними, а спрашивают как раз о том, кто там стоит
		boolean open = false;
		for (Vec3 aside : ASIDE) {
			cover = over(level, middle.x + aside.x, middle.y + aside.y, middle.z + aside.z, stop);
			if (cover == Cover.ROOFED) {
				return true;
			}
			open |= cover == Cover.OPEN;
		}
		return !open;
	}

	/** Сколько неба в этой клетке у самого мира, без кораблей. */
	private static int bare(Level level, BlockPos pos) {
		return level.getLightEngine().getLayerListener(LightLayer.SKY).getLightValue(pos);
	}

	/** Клетка мира, по которой судят о небе над этой точкой: в сухом трюме ниже моря — та, что над морем. */
	private static BlockPos sky(Level level, double x, double y, double z) {
		BlockPos place = BlockPos.containing(x, y, z);
		if (level.getFluidState(place).isEmpty() || Depths.hull(level, x, y, z) == null) {
			return place;
		}
		BlockPos.MutableBlockPos up = place.mutable();
		while (up.getY() < level.getMaxY() && !level.getFluidState(up).isEmpty()) {
			up.move(Direction.UP);
		}
		return up;
	}

	/** Нет ли над этой клеткой блоков мира. */
	private static boolean clear(Level level, BlockPos place) {
		return level.getHeight(Heightmap.Types.MOTION_BLOCKING, place.getX(), place.getZ()) <= place.getY();
	}

	private static Biome.Precipitation climate(Level level, BlockPos place) {
		return level.getBiome(place).value().getPrecipitationAt(place, level.getSeaLevel());
	}

	// точки мира

	/** Видно ли из этой точки мира небо: не закрывают его ни мир, ни корабли. */
	public static boolean open(Level level, double x, double y, double z) {
		return bare(level, sky(level, x, y, z)) >= OPEN && over(level, x, y, z, Ray.SUN) == Cover.OPEN;
	}

	/** Что падает в эту точку мира. */
	public static Biome.Precipitation falls(Level level, double x, double y, double z) {
		if (!level.isRaining() || !open(level, x, y, z)) {
			return Biome.Precipitation.NONE;
		}
		BlockPos sky = sky(level, x, y, z);
		return clear(level, sky) && over(level, x, y, z, Ray.RAIN) == Cover.OPEN ? climate(level, sky) : Biome.Precipitation.NONE;
	}

	// клетки

	/** Одни ли здесь блоки мира: тогда на все вопросы о небе верно отвечает сама игра. */
	public static boolean plain(Level level, BlockPos pos) {
		return !Yard.contains(pos) && near(level, pos.getX(), pos.getZ()).isEmpty();
	}

	/** Середина клетки двора в мире, чуть выше: вертикаль не должна идти точно по швам между блоками. */
	private static Vec3 middle(Level level, BlockPos yard) {
		return Constructs.toWorld(level, Vec3.atCenterOf(yard)).add(0, NUDGE, 0);
	}

	/** Видно ли небо из этой клетки, мира или двора. */
	public static boolean open(Level level, BlockPos pos) {
		if (Yard.contains(pos)) {
			Vec3 at = middle(level, pos);
			return open(level, at.x, at.y, at.z);
		}
		return bare(level, sky(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)) >= OPEN && !roofed(level, pos, Ray.SUN);
	}

	/** Что падает на эту клетку, мира или двора. */
	public static Biome.Precipitation falls(Level level, BlockPos pos) {
		if (Yard.contains(pos)) {
			Vec3 at = middle(level, pos);
			return falls(level, at.x, at.y, at.z);
		}
		if (!level.isRaining() || !open(level, pos)) {
			return Biome.Precipitation.NONE;
		}
		BlockPos sky = sky(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
		return clear(level, sky) && !roofed(level, pos, Ray.RAIN) ? climate(level, sky) : Biome.Precipitation.NONE;
	}

	/** Ляжет ли снег и встанет ли лёд на верх этого столбца, в мире или во дворе. {@code top} — клетка над его последним блоком. */
	public static boolean settles(ServerLevel level, BlockPos top) {
		if (!Yard.contains(top)) {
			// под кораблём снега нет, а море внутри корпуса и вплотную к нему не замерзает
			return plain(level, top) || !roofed(level, top, Ray.RAIN) && Depths.hull(level, top.getX() + 0.5, top.getY() - 0.5, top.getZ() + 0.5) == null
					&& ServerConstructs.of(level).walking().fits(new AABB(top).expandTowards(0, -1, 0).deflate(1 / 16.0));
		}
		Construct ship = Constructs.at(level, top);
		if (ship == null || ship.frame().turnIn(UP).y < STEEP) {
			return false;
		}
		Vec3 at = middle(level, top);
		return open(level, at.x, at.y, at.z) && clear(level, sky(level, at.x, at.y, at.z)) && over(level, at.x, at.y, at.z, Ray.RAIN) == Cover.OPEN;
	}

	// свет, по которому живёт сервер: растут ли растения, появятся ли монстры. У игрока он считается точнее, в client/light

	/** @param own что говорит об этой клетке световой движок */
	public static int light(ServerLevel level, LightLayer layer, BlockPos pos, int own) {
		if (Yard.contains(pos)) {
			return layer == LightLayer.SKY ? sky(level, pos) : glow(level, pos, own);
		}
		return layer == LightLayer.SKY ? shade(level, pos, own) : lamps(level, pos, null, own);
	}

	/** То же об обоих сразу. {@code dark} — на сколько небо темнее дневного. */
	public static int light(ServerLevel level, BlockPos pos, int dark, int own) {
		return own >= LAMP && plain(level, pos) ? own
				: Math.max(level.getBrightness(LightLayer.BLOCK, pos), level.getBrightness(LightLayer.SKY, pos) - dark);
	}

	/** Сколько неба в этой клетке конструкции. */
	private static int sky(ServerLevel level, BlockPos yard) {
		int own = bare(level, yard); // во дворе вокруг корабля пусто, и темно там только под его же крышей
		if (Constructs.at(level, yard) == null) {
			return own;
		}
		Vec3 at = middle(level, yard);
		int world = bare(level, sky(level, at.x, at.y, at.z));
		return world == 0 ? 0 : Math.min(world, over(level, at.x, at.y, at.z, Ray.SUN) == Cover.OPEN ? OPEN : Math.min(own, SHADE));
	}

	/** Сколько неба в этой клетке мира: внутри корабля — столько же, сколько в его клетке на том же месте. */
	private static int shade(ServerLevel level, BlockPos pos, int own) {
		Vec3 middle = Vec3.atCenterOf(pos);
		for (Construct ship : near(level, middle.x, middle.z)) {
			BlockPos yard = own > 0 && ship.bounds().contains(middle) ? free(level, ship, middle) : null;
			if (yard != null && holds(ship, yard)) {
				own = Math.min(own, sky(level, yard));
			}
		}
		return own;
	}

	/** Свет ламп в этой клетке конструкции. Чужой входит в неё там же, где и небо, и не ярче его: в закрытую каюту с улицы не светит. */
	private static int glow(ServerLevel level, BlockPos yard, int own) {
		Construct ship = Constructs.at(level, yard);
		int open = ship == null ? 0 : bare(level, yard);
		if (open <= own) {
			return own;
		}
		BlockPos place = BlockPos.containing(middle(level, yard));
		return Math.max(own, Math.min(open, lamps(level, place, ship, lamp(level, place))));
	}

	/** Свет ламп в этой клетке мира вместе с теми, что на кораблях: рядом с освещённой палубой монстры не появляются. */
	private static int lamps(ServerLevel level, BlockPos pos, @Nullable Construct except, int light) {
		Vec3 at = Vec3.atCenterOf(pos);
		int inside = 0, open = OPEN;
		for (Construct ship : Constructs.of(level).near(new AABB(at, at).inflate(LAMP))) {
			BlockPos yard = ship == except ? null : free(level, ship, at);
			if (yard != null && holds(ship, yard)) {
				inside = Math.max(inside, lamp(level, yard));
				open = Math.min(open, bare(level, yard));
			} else if (yard != null) {
				light = Math.max(light, lamp(level, yard));
			}
		}
		return Math.max(inside, Math.min(light, open));
	}

	/**
	 * Выпускает свет ламп за край чанков корабля. Внутри них он сохранился на диске, а снаружи чанков нет: разлившееся туда приходится
	 * разливать заново.
	 */
	static void spill(ServerConstruct ship) {
		LevelLightEngine engine = ship.level().getLightEngine();
		int low = (ship.zero.getY() + Mth.floor(ship.box().minY) >> 4) - 1, high = (ship.zero.getY() + Mth.floor(ship.box().maxY) >> 4) + 1;
		for (long column : ship.columns()) {
			int x = ChunkPos.getX(column), z = ChunkPos.getZ(column);
			for (Direction side : Direction.Plane.HORIZONTAL) {
				if (ship.columns().contains(ChunkPos.asLong(x + side.getStepX(), z + side.getStepZ()))) {
					continue;
				}
				for (int y = low; y <= high; y++) {
					SectionPos section = SectionPos.of(x, y, z);
					DataLayer light = engine.getLayerListener(LightLayer.BLOCK).getDataLayerData(section);
					for (int i = 0; light != null && !light.isEmpty() && i < 256; i++) {
						int inX = side.getStepX() == 0 ? i & 15 : side.getStepX() > 0 ? 15 : 0, inZ = side.getStepZ() == 0 ? i & 15 : side.getStepZ() > 0 ? 15 : 0;
						if (light.get(inX, i >> 4, inZ) > 1) {
							// клетка за краем спросит соседей и возьмёт свет у этой
							engine.checkBlock(section.origin().offset(inX + side.getStepX(), i >> 4, inZ + side.getStepZ()));
						}
					}
				}
			}
		}
	}

	private static int lamp(Level level, BlockPos pos) {
		return level.getLightEngine().getLayerListener(LightLayer.BLOCK).getLightValue(pos);
	}

	/** Клетка двора, о которой на самом деле спрашивают: в середине клетки мира или рядом, где нет глухого блока. {@code null} — здесь только они. */
	private static @Nullable BlockPos free(ServerLevel level, Construct ship, Vec3 middle) {
		for (int i = -1; i < ASIDE.length; i++) {
			BlockPos yard = BlockPos.containing(ship.toYard(i < 0 ? middle : middle.add(ASIDE[i])));
			if (level.getBlockState(yard).getLightBlock() < OPEN) {
				return yard;
			}
		}
		return null;
	}

	/** Среди блоков ли корабля эта клетка двора, а не рядом с ними. */
	private static boolean holds(Construct ship, BlockPos yard) {
		return ship.box().contains(yard.getX() - ship.zero.getX() + 0.5, yard.getY() - ship.zero.getY() + 0.5, yard.getZ() - ship.zero.getZ() + 0.5);
	}
}
