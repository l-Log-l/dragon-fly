package dev.dragonfly.client.rubble;

import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.rubble.Look.Shape;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.construct.Tremor;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Что разлетается от ударов: пыль, осколки, искры. Всё — от настоящих блоков: пыль того же цвета, осколки — кусочки той же картинки, а
 * сколько чего и как оно летит, говорит {@link Look вещество}.
 *
 * <p>Упавшее вытесняет из-под себя воздух, и пыль, которую он поднял, расходится низким кольцом: быстро трогается, быстро тормозит и,
 * набирая воздух, раздувается. Клубится она в потоке Арнольда — Бельтрами — Чилдресса: он вихревой, нигде не сгущается, а считать в нём
 * нечего — шесть синусов.
 */
public final class Rubble {
	private static final Rubble INSTANCE = new Rubble();
	/** Больше стольких клубов, осколков и искр сразу не бывает, и чем их больше, тем скупее прибавляются новые. */
	private static final int PUFFS = 420, CHIPS = 1100, SPARKS = 320;
	/** Дальше стольких блоков осколков уже не разглядеть. */
	private static final double FINE = 56;
	/** За один ход летящее не сдвигается дальше: иначе оно проскочило бы сквозь стену. */
	private static final double STRIDE = 0.4;
	/** У настройки «Частицы: меньше» остаётся такая доля, а у «минимум» — такая, и без пыли. */
	private static final double FEWER = 0.4, FEWEST = 0.15;
	/** Под дождём пыль прибивает: остаётся такая доля. */
	private static final float WET = 0.35f;
	/** Отскочивший медленнее этого уже никуда не летит, блоков за тик. */
	private static final double LEAST_WAY = 0.045;
	/** Стук тише этого не слышен, блоков за тик. */
	private static final double QUIET = 0.05;
	/** Осколок, родившийся в тесноте, выбрасывает наружу, но не дальше стольких шагов. */
	private static final int CRAMPED = 10;
	private static final double SQUEEZE = 0.55;

	private final List<Puff> puffs = new ArrayList<>();
	private final List<Chip> chips = new ArrayList<>();
	private final List<Spark> sparks = new ArrayList<>();
	private final BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
	private @Nullable ClientLevel level;
	private RandomSource random = RandomSource.create();
	private long time;
	/** Корабль, в который упёрся последний вопрос {@link #solid}. */
	private @Nullable ClientConstruct hull;
	/** Где и когда ударилось в последний раз и куда от этого места свободно. */
	private Vec3 struck = Vec3.ZERO, open = new Vec3(0, 1, 0);
	private long when;

	private Rubble() {
	}

	public static Rubble get() {
		return INSTANCE;
	}

	/** Сколько всего сейчас летает и лежит. */
	public int size() {
		return puffs.size() + chips.size() + sparks.size();
	}

	List<Puff> puffs() {
		return puffs;
	}

	List<Chip> chips() {
		return chips;
	}

	List<Spark> sparks() {
		return sparks;
	}

	// что случилось

	/**
	 * Ударилось тяжёлое.
	 *
	 * @param first не тише ли недавних: скрежет — это много ударов подряд, и каждый кольца не поднимает
	 */
	public void strike(Minecraft client, QuakePayload blow, Tremor tremor, boolean first) {
		double amount = amount(client, blow.at());
		if (amount == 0) {
			return;
		}
		Vec3 at = blow.at();
		Vec3 up = new Vec3(blow.normal().x(), blow.normal().y(), blow.normal().z());
		Vector3f sideways = new Vector3f().orthogonalizeUnit(blow.normal());
		Vec3 side = new Vec3(sideways.x, sideways.y, sideways.z), ahead = up.cross(side);
		struck = at;
		open = up;
		when = time;
		double power = Mth.clamp(Math.log10(tremor.energy() / Tremor.LEAST) / 3, 0, 1.7), wide = first ? tremor.size() : 0.5 * tremor.size();
		Crumb ground = Crumb.of(level, blow.ground().isAir() ? blow.fallen() : blow.ground(), BlockPos.containing(at));

		int ring = count(amount * (first ? 10 + 30 * power : 1.5 + 2 * power)), thrown = count(amount * (first ? 8 + 26 * power : 3));
		double start = random.nextDouble() * Mth.TWO_PI;
		for (int i = 0; i < ring; i++) {
			double angle = start + Mth.TWO_PI * (i + random.nextDouble()) / ring;
			Vec3 out = side.scale(Math.cos(angle)).add(ahead.scale(Math.sin(angle)));
			Vec3 from = at.add(out.scale(wide * Mth.nextDouble(random, 1.05, 1.4)));
			// под каждым клубом — своя земля: на пашне у скалы пылит и то, и другое
			Vec3 on = surface(from, up);
			Crumb own = on == null ? ground : under(on, up, ground);
			if (random.nextFloat() * 1.2f > own.look.dust()) {
				continue;
			}
			double fast = (0.15 + 0.38 * power) * Mth.nextDouble(random, 0.7, 1.15), rise = i % 4 == 0 && power > 0.4 ? 0.14 + 0.22 * power * random.nextDouble() : Mth.nextDouble(random, 0.01, 0.05);
			puff(own, (on == null ? from : on).add(up.scale(0.2)), out.scale(i % 4 == 0 && power > 0.4 ? fast * 0.4 : fast).add(up.scale(rise)),
					(float) ((0.38 + 0.38 * power) * Mth.nextDouble(random, 0.75, 1.25)));
		}
		for (int i = 0; i < thrown; i++) {
			double angle = random.nextDouble() * Mth.TWO_PI;
			Vec3 out = side.scale(Math.cos(angle)).add(ahead.scale(Math.sin(angle)));
			Vec3 from = at.add(out.scale(wide * Mth.nextDouble(random, 1, 1.3))), on = surface(from, up);
			Crumb own = on == null ? ground : under(on, up, ground);
			// из цельного вылетает только крошка, а рыхлое — комьями, под 45°
			if (!own.look.loose() && random.nextInt(3) != 0) {
				continue;
			}
			double fast = (0.12 + 0.2 * power) * Mth.nextDouble(random, 0.35, 1.2);
			chip(own, (on == null ? from : on).add(up.scale(0.12)), out.scale(fast).add(up.scale(fast * Mth.nextDouble(random, 0.7, 1.7))), up);
		}

		Debris one = Materials.debris(blow.ground()), other = Materials.debris(blow.fallen());
		if (one == Debris.METAL && hard(other) || other == Debris.METAL && hard(one)) {
			int hot = room(SPARKS, sparks.size(), amount * (first ? 12 + 26 * power : 4 + 4 * power));
			for (int i = 0; i < hot; i++) {
				double angle = random.nextDouble() * Mth.TWO_PI, fast = (0.2 + 0.25 * power) * Mth.nextDouble(random, 0.4, 1.3);
				Vec3 out = side.scale(Math.cos(angle)).add(ahead.scale(Math.sin(angle)));
				spark(at.add(out.scale(wide * Mth.nextDouble(random, 0.9, 1.1))).add(up.scale(0.1)), out.scale(fast).add(up.scale(fast * random.nextDouble())));
			}
		}
	}

	private static boolean hard(Debris kind) {
		return kind == Debris.METAL || kind == Debris.STONE || kind == Debris.GRAVEL;
	}

	/** Блоки сломались: каждый рассыпается там, где стоял. */
	public void scatter(Minecraft client, RubblePayload payload) {
		if (level == null || level != client.level) {
			return;
		}
		List<Vec3> places = new ArrayList<>();
		Vec3 middle = Vec3.ZERO;
		for (RubblePayload.Piece piece : payload.pieces()) {
			Vec3 at = Constructs.toWorld(level, Vec3.atCenterOf(piece.pos()));
			places.add(at);
			middle = middle.add(at.scale(1.0 / payload.pieces().size()));
		}
		double more = Math.pow(payload.each(), 0.35);
		for (int i = 0; i < places.size(); i++) {
			RubblePayload.Piece piece = payload.pieces().get(i);
			Vec3 at = places.get(i);
			double amount = amount(client, at) * more;
			if (amount == 0) {
				continue;
			}
			Construct ship = Constructs.at(level, piece.pos());
			// куски корабля летят дальше вместе с ним, а разбрасывает их от середины пролома туда, где свободно
			Vec3 with = ship == null ? Vec3.ZERO : ship.speed(at).scale(0.5);
			Vec3 free = time - when < 3 && at.closerThan(struck, 24) ? open : new Vec3(0, 1, 0);
			Vec3 away = at.subtract(middle).normalize().add(free.scale(0.8));
			double fast = 0.06 + Math.min(piece.speed(), 60) / 20.0 * 0.17;
			Crumb crumb = Crumb.of(level, piece.what(), BlockPos.containing(at));
			AABB box = box(piece.what(), piece.pos());
			int pieces = count(amount * crumb.look.pieces()), dust = count(amount * crumb.look.dust());
			for (int j = 0; j < pieces; j++) {
				Vec3 way = spray(away, fast, 0.7);
				chip(crumb, inside(ship, piece.pos(), box), with.add(way), away);
			}
			for (int j = 0; j < dust; j++) {
				Vec3 from = out(inside(ship, piece.pos(), box), away);
				if (from != null) {
					puff(crumb, from, with.add(spray(away, fast * 0.6, 0.5)), Mth.nextFloat(random, 0.32f, 0.6f));
				}
			}
			if (crumb.kind == Debris.METAL && piece.speed() > 5) {
				int hot = room(SPARKS, sparks.size(), amount * 5);
				for (int j = 0; j < hot; j++) {
					spark(inside(ship, piece.pos(), box), with.add(spray(away, fast * 1.4, 1)));
				}
			}
		}
	}

	private Vec3 spray(Vec3 away, double fast, double wild) {
		return away.add(random.nextGaussian() * wild, random.nextGaussian() * wild, random.nextGaussian() * wild).scale(fast * Mth.nextDouble(random, 0.4, 1.1));
	}

	/** Осколки забора рождаются в самом заборе, а не по всей его клетке. */
	private AABB box(BlockState what, BlockPos pos) {
		VoxelShape shape = what.getShape(level, pos);
		return shape.isEmpty() ? new AABB(0, 0, 0, 1, 1, 1) : shape.bounds();
	}

	private Vec3 inside(@Nullable Construct ship, BlockPos pos, AABB box) {
		double x = pos.getX() + Mth.lerp(random.nextDouble(), box.minX, box.maxX), y = pos.getY() + Mth.lerp(random.nextDouble(), box.minY, box.maxY), z = pos.getZ() + Mth.lerp(random.nextDouble(), box.minZ, box.maxZ);
		return ship == null ? new Vec3(x, y, z) : ship.toWorld(x, y, z);
	}

	/** Какую долю всего задуманного здесь стоит показать. */
	private double amount(Minecraft client, Vec3 at) {
		if (level == null || level != client.level) {
			return 0;
		}
		double far = client.gameRenderer.getMainCamera().position().distanceTo(at);
		ParticleStatus most = client.options.particles().get();
		return Mth.clamp(1.6 - far / 100, 0.25, 1) * (most == ParticleStatus.ALL ? 1 : most == ParticleStatus.DECREASED ? FEWER : FEWEST);
	}

	/** Дробное число: 2,3 — это чаще два, а иногда три. */
	private int count(double amount) {
		return Mth.floor(amount + random.nextDouble());
	}

	/** Сколько из них ещё поместится. */
	private int room(int most, int now, double want) {
		double free = 1 - (double) now / most;
		return free <= 0 ? 0 : count(want * free * free);
	}

	// рождение

	private void puff(Crumb of, Vec3 at, Vec3 way, float size) {
		Minecraft client = Minecraft.getInstance();
		Look look = of.look;
		if (client.options.particles().get() == ParticleStatus.MINIMAL || room(PUFFS, puffs.size(), 1) == 0 || wet(at.x, at.y, at.z)) {
			return;
		}
		boolean rain = level.isRainingAt(cell.set(at.x, at.y + 1, at.z));
		if (rain && random.nextFloat() > WET) {
			return;
		}
		int life = (int) (look.lasts() * Mth.nextFloat(random, 0.7f, 1.35f) * (0.6f + size) * (rain ? 0.6f : 1));
		Puff puff = new Puff(at.x, at.y, at.z, way.x, way.y, way.z, look, of.dust, size, Math.max(life, 8), random);
		puff.light = light(at);
		puffs.add(puff);
	}

	/** @param away куда его выбросит, если там, где он родился, тесно */
	private void chip(Crumb of, Vec3 from, Vec3 way, Vec3 away) {
		if (of.look.pieces() == 0 || !of.common() || room(CHIPS, chips.size(), 1) == 0 || Minecraft.getInstance().gameRenderer.getMainCamera().position().distanceTo(from) > FINE * Mth.nextDouble(random, 0.6, 1)) {
			return;
		}
		Vec3 at = out(from, away);
		if (at == null) {
			return;
		}
		Chip chip = new Chip(at.x, at.y, at.z, way.x, way.y, way.z, of, random);
		chip.light = light(at);
		chips.add(chip);
	}

	private void spark(Vec3 at, Vec3 way) {
		if (!wet(at.x, at.y, at.z)) {
			sparks.add(new Spark(at.x, at.y, at.z, way.x, way.y, way.z, random));
		}
	}

	/** Ближайшее свободное место в эту сторону: блок ломается под тем, что в него врезалось, а обломки летят из-под него. {@code null} — выхода нет. */
	private @Nullable Vec3 out(Vec3 from, Vec3 away) {
		if (!solid(from.x, from.y, from.z)) {
			return from;
		}
		Vec3 step = away.add(random.nextGaussian() * 0.3, random.nextGaussian() * 0.3, random.nextGaussian() * 0.3).normalize().scale(SQUEEZE);
		for (int i = 0; i < CRAMPED; i++) {
			from = from.add(step);
			if (!solid(from.x, from.y, from.z)) {
				return from;
			}
		}
		return null;
	}

	// что вокруг

	/** Поверхность под этой точкой, не дальше нескольких блоков вниз или вверх. */
	private @Nullable Vec3 surface(Vec3 at, Vec3 up) {
		Vec3 now = at.add(up.scale(0.05));
		if (solid(now.x, now.y, now.z)) {
			// упавшее проломило землю: пыль поднимается с края ямы, а не из глубины
			for (int i = 0; i < 6; i++) {
				now = now.add(up);
				if (!solid(now.x, now.y, now.z)) {
					return now.subtract(up.scale(0.6));
				}
			}
			return null;
		}
		for (int i = 0; i < 3; i++) {
			Vec3 next = now.subtract(up);
			if (solid(next.x, next.y, next.z)) {
				return now;
			}
			now = next;
		}
		return null;
	}

	/** Что лежит под этим местом: снег на камне пылит снегом. */
	private Crumb under(Vec3 at, Vec3 up, Crumb otherwise) {
		if (hull != null) {
			return otherwise;
		}
		for (double deep = 0; deep < 1.6; deep += 0.5) {
			BlockPos pos = BlockPos.containing(at.subtract(up.scale(deep)));
			BlockState state = level.getBlockState(pos);
			if (!state.isAir() && !state.liquid() && Materials.debris(state) != Debris.LEAVES) {
				return Crumb.of(level, state, pos);
			}
		}
		return otherwise;
	}

	/** Твёрдо ли в этой точке: блок мира это или корабля. */
	private boolean solid(double x, double y, double z) {
		hull = null;
		cell.set(x, y, z);
		if (fills(level.getBlockState(cell), x - cell.getX(), y - cell.getY(), z - cell.getZ())) {
			return true;
		}
		for (ClientConstruct ship : ClientConstructs.of(level).over(x, z)) {
			if (ship.bounds().contains(x, y, z)) {
				Vec3 yard = ship.toYard(x, y, z);
				cell.set(yard.x, yard.y, yard.z);
				if (fills(level.getBlockState(cell), yard.x - cell.getX(), yard.y - cell.getY(), yard.z - cell.getZ())) {
					hull = ship;
					return true;
				}
			}
		}
		return false;
	}

	private boolean fills(BlockState state, double x, double y, double z) {
		if (state.isAir()) {
			return false;
		}
		VoxelShape shape = state.getCollisionShape(level, cell);
		if (shape == Shapes.block()) {
			return true;
		}
		if (shape.isEmpty() || y >= shape.max(Direction.Axis.Y)) {
			return false;
		}
		boolean[] found = {false};
		shape.forAllBoxes((x1, y1, z1, x2, y2, z2) -> found[0] |= x >= x1 && x < x2 && y >= y1 && y < y2 && z >= z1 && z < z2);
		return found[0];
	}

	private boolean wet(double x, double y, double z) {
		cell.set(x, y, z);
		return !level.getFluidState(cell).isEmpty() && !Depths.at(level, cell.immutable(), x, y, z, level.getFluidState(cell)).isEmpty();
	}

	/** Свет там, где только что был целый блок, ещё не посчитан: берётся самый яркий из ближних. */
	private int light(Vec3 at) {
		int block = 0, sky = 0;
		for (int i = 0; i < 3; i++) {
			int here = LevelRenderer.getLightColor(level, BlockPos.containing(at.add(open.scale(i))));
			block = Math.max(block, LightTexture.block(here));
			sky = Math.max(sky, LightTexture.sky(here));
		}
		return LightTexture.pack(block, sky);
	}

	/** @param last сколько света было там, откуда оно прилетело: внутри блока темно, и накрытый упавшим клуб почернел бы. Меняется он не рывком. */
	private int light(double x, double y, double z, int last) {
		if (solid(x, y, z)) {
			return last;
		}
		int here = LevelRenderer.getLightColor(level, BlockPos.containing(x, y, z));
		return LightTexture.pack(toward(LightTexture.block(last), LightTexture.block(here)), toward(LightTexture.sky(last), LightTexture.sky(here)));
	}

	private static int toward(int from, int to) {
		return from + (to > from ? to - from + 1 : to - from - 1) / 2;
	}

	// жизнь

	public void tick(Minecraft client) {
		if (level != client.level) {
			level = client.level;
			puffs.clear();
			chips.clear();
			sparks.clear();
		}
		if (level == null || client.isPaused() || !level.tickRateManager().runsNormally() || puffs.isEmpty() && chips.isEmpty() && sparks.isEmpty()) {
			return;
		}
		time++;
		random = level.getRandom();
		puffs.removeIf(puff -> !roll(puff));
		chips.removeIf(chip -> !fly(chip));
		sparks.removeIf(spark -> !burn(spark));
	}

	private static void remember(Bit bit) {
		bit.oldX = bit.x;
		bit.oldY = bit.y;
		bit.oldZ = bit.z;
	}

	/** Клуб катится: тормозит о воздух, закручивается, у стены поднимается вдоль неё. */
	private boolean roll(Puff puff) {
		remember(puff);
		if (++puff.age >= puff.life) {
			return false;
		}
		double large = 0.9, fine = 2.1, slow = time * 0.013, stir = 0.0016 + 0.02 * puff.speed();
		double x = puff.x * large + slow, y = puff.y * large + slow * 0.7, z = puff.z * large - slow, x2 = puff.x * fine - slow, y2 = puff.y * fine, z2 = puff.z * fine + slow;
		puff.wayX = 0.885 * puff.wayX + stir * (Math.sin(z) + Math.cos(y) + 0.6 * (Math.sin(z2) + Math.cos(y2)));
		puff.wayY = 0.885 * puff.wayY + stir * 0.7 * (Math.sin(x) + Math.cos(z) + 0.6 * (Math.sin(x2) + Math.cos(z2))) + puff.lift;
		puff.wayZ = 0.885 * puff.wayZ + stir * (Math.sin(y) + Math.cos(x) + 0.6 * (Math.sin(y2) + Math.cos(x2)));
		double nextX = puff.x + puff.wayX, nextY = puff.y + puff.wayY, nextZ = puff.z + puff.wayZ;
		if (solid(nextX, nextY, nextZ)) {
			boolean wall = solid(nextX, puff.y, nextZ);
			if (wall) {
				puff.wayY += 0.45 * Math.hypot(puff.wayX, puff.wayZ);
				puff.wayX *= 0.25;
				puff.wayZ *= 0.25;
				nextX = puff.x;
				nextZ = puff.z;
				nextY = puff.y + puff.wayY;
			}
			if (!wall || solid(nextX, nextY, nextZ)) {
				puff.wayY = 0;
				nextY = puff.y;
			}
			if (solid(nextX, nextY, nextZ)) {
				nextX = puff.x;
				nextZ = puff.z;
			}
		}
		puff.x = nextX;
		puff.y = nextY;
		puff.z = nextZ;
		puff.grow();
		if ((puff.age + puff.kind) % 4 == 0) {
			puff.light = light(puff.x, puff.y, puff.z, puff.light);
			// в воде пыль сразу мутнеет и пропадает
			puff.age += wet(puff.x, puff.y, puff.z) ? 12 : 0;
		}
		return true;
	}

	private boolean fly(Chip chip) {
		remember(chip);
		chip.tumble();
		if (++chip.age >= chip.life || chip.y < level.getMinY() - 16) {
			return false;
		}
		if (chip.rests) {
			rest(chip);
			return true;
		}
		Look look = chip.of.look;
		double weight = look.weight(), drag = look.drag();
		if (wet(chip.x, chip.y, chip.z)) {
			weight = look.floats() ? -0.01 : weight * 0.3;
			drag = 0.82;
		}
		chip.wayX *= drag;
		chip.wayY = (chip.wayY - weight) * drag;
		chip.wayZ *= drag;
		if (look.shape() == Shape.FLAKE) {
			// лёгкое и плоское падает, качаясь
			double sway = 0.012 * Math.cos(0.22 * chip.age + chip.phase);
			chip.wayX += sway * Math.cos(chip.phase);
			chip.wayZ += sway * Math.sin(chip.phase);
		}
		int steps = Mth.clamp(Mth.ceil(chip.speed() / STRIDE), 1, 8);
		for (int i = 0; i < steps && !chip.rests; i++) {
			step(chip, 1.0 / steps, look.bounce(), (i + random.nextDouble()) / steps);
		}
		if (chip.age % 5 == 0) {
			chip.light = light(chip.x, chip.y, chip.z, chip.light);
		}
		return true;
	}

	/** Сдвигает на часть пути и отражает от того, во что упёрся. {@code moment} — на какой это доле тика. */
	private void step(Chip chip, double part, double bounce, double moment) {
		double nextY = chip.y + chip.wayY * part;
		if (solid(chip.x, nextY, chip.z)) {
			ClientConstruct deck = hull;
			knock(chip, Math.abs(chip.wayY), moment);
			if (chip.wayY < 0) {
				double free = chip.y, stuck = nextY;
				for (int i = 0; i < 5; i++) {
					double middle = (free + stuck) / 2;
					if (solid(chip.x, middle, chip.z)) {
						stuck = middle;
					} else {
						free = middle;
					}
				}
				nextY = free;
				if (-chip.wayY * bounce < LEAST_WAY) {
					land(chip, nextY, deck);
					return;
				}
			} else {
				nextY = chip.y;
			}
			chip.wayY *= -bounce;
			chip.wayX *= 0.4 + bounce;
			chip.wayZ *= 0.4 + bounce;
			chip.knock(0.6f);
		}
		chip.y = nextY;
		double nextX = chip.x + chip.wayX * part, nextZ = chip.z + chip.wayZ * part;
		if (solid(nextX, chip.y, chip.z)) {
			knock(chip, Math.abs(chip.wayX), moment);
			chip.wayX *= -bounce;
			nextX = chip.x;
			chip.knock(0.8f);
		}
		if (solid(nextX, chip.y, nextZ)) {
			knock(chip, Math.abs(chip.wayZ), moment);
			chip.wayZ *= -bounce;
			nextZ = chip.z;
			chip.knock(0.8f);
		}
		chip.x = nextX;
		chip.z = nextZ;
	}

	/** Слышно каждый осколок: обо что он стукнулся, запомнил последний вопрос {@link #solid}. */
	private void knock(Chip chip, double fast, double moment) {
		if (fast > QUIET) {
			Studio.get().knock(Minecraft.getInstance(), chip.of.state, 2 * Math.max(chip.wide, chip.deep), 20 * fast, level.getBlockState(cell), moment, chip.x, chip.y, chip.z);
		}
	}

	private void land(Chip chip, double y, @Nullable ClientConstruct deck) {
		chip.y = y;
		chip.lie();
		chip.y += chip.high;
		chip.deck = deck;
		if (deck != null) {
			chip.spot = deck.toYard(chip.x, chip.y, chip.z);
		}
		chip.light = light(chip.x, chip.y, chip.z, chip.light);
	}

	/** Лежащий на палубе едет вместе с ней. А из-под лежащего могли выбить и опору. */
	private void rest(Chip chip) {
		if (chip.deck != null) {
			if (Constructs.at(level, chip.spot.x, chip.spot.z) != chip.deck) {
				chip.deck = null;
				chip.rests = false;
				return;
			}
			Vec3 at = chip.deck.toWorld(chip.spot.x, chip.spot.y, chip.spot.z);
			chip.x = at.x;
			chip.y = at.y;
			chip.z = at.z;
		}
		if ((chip.age & 7) == 0) {
			chip.light = light(chip.x, chip.y, chip.z, chip.light);
			if (!solid(chip.x, chip.y - chip.high - 0.06, chip.z)) {
				chip.rests = false;
				chip.deck = null;
			}
		}
	}

	private boolean burn(Spark spark) {
		remember(spark);
		if (++spark.age >= spark.life) {
			return false;
		}
		spark.wayY -= 0.035;
		spark.wayX *= 0.97;
		spark.wayY *= 0.97;
		spark.wayZ *= 0.97;
		double nextX = spark.x + spark.wayX, nextY = spark.y + spark.wayY, nextZ = spark.z + spark.wayZ;
		if (solid(nextX, nextY, nextZ)) {
			if (solid(spark.x, nextY, spark.z)) {
				spark.wayY *= -0.45;
				nextY = spark.y;
			} else {
				spark.wayX *= -0.45;
				spark.wayZ *= -0.45;
				nextX = spark.x;
				nextZ = spark.z;
			}
		}
		if (wet(nextX, nextY, nextZ)) {
			return false;
		}
		spark.x = nextX;
		spark.y = nextY;
		spark.z = nextZ;
		return true;
	}
}
