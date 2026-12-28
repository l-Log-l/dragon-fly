package dev.dragonfly.client.rubble;

import dev.dragonfly.Tuning;
import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.rubble.Look.Shape;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Tremor;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Что разлетается от ударов: пыль, осколки, искры. Всё — от настоящих блоков: пыль того же цвета, осколки — кусочки той же картинки, а
 * сколько чего и как оно летит, говорит {@link Look вещество}.
 *
 * <p>Упавшее вытесняет из-под себя воздух, и пыль, которую он поднял, расходится {@link Rim от его края} низким кольцом: быстро трогается
 * и тормозит, набирая воздух. Клубится она в потоке Арнольда — Бельтрами — Чилдресса: он вихревой, нигде не сгущается, а считать в нём
 * нечего — шесть синусов.
 */
public final class Rubble {
	private static final Rubble INSTANCE = new Rubble();
	/** Больше стольких клубов, осколков и искр сразу не бывает, и чем их больше, тем скупее прибавляются новые. */
	private static final int PUFFS = 700, CHIPS = 1100, SPARKS = 320;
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
	/** Крошка из-под упавшего вылетает по его краю, пока он не старше стольких тиков. */
	private static final int LINGERS = 3;
	/** Свет клетки перечитывают не чаще: над кучей кораблей он дорог, а клубов и осколков в одной клетке бывают десятки. */
	private static final int LIT = 4;
	/** Больше стольких клеток не помнят. */
	private static final int CELLS = 4096;

	/** Где это появится и куда полетит. */
	private record Birth(Vec3 at, Vec3 way) {
	}

	private final List<Puff> puffs = new ArrayList<>();
	private final List<Chip> chips = new ArrayList<>();
	private final List<Spark> sparks = new ArrayList<>();
	private final BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
	/** Свет клеток: в старшей половине — когда его прочли. */
	private final Long2LongOpenHashMap lights = new Long2LongOpenHashMap();
	private @Nullable ClientLevel level;
	private Walls walls;
	private RandomSource random = RandomSource.create();
	private long time;
	/** Край последнего упавшего, когда это было и куда от него свободно. */
	private @Nullable Rim rim;
	private long when;
	private Vec3 open = new Vec3(0, 1, 0);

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
		Vec3 at = blow.at(), up = new Vec3(blow.normal().x(), blow.normal().y(), blow.normal().z());
		ClientConstruct ship = blow.body() == 0 ? null : ClientConstructs.of(level).get(blow.body());
		Crumb ground = Crumb.of(level, blow.ground().isAir() ? blow.fallen() : blow.ground(), BlockPos.containing(at));
		open = up;
		when = time;
		rim = Rim.of(walls, ship, at, up, tremor.size(), Math.min(amount, 1), ground, random);
		if (rim.spots().isEmpty()) {
			return;
		}
		double power = Mth.clamp(Math.log10(tremor.energy() / Tremor.LEAST) / 3, 0, 1.7), grand = rim.grand(), more = rim.more();
		int ring = count(amount * more * (first ? 10 + 30 * power : 1.5 + 2 * power)), thrown = count(amount * more * (first ? 8 + 26 * power : 3));
		int turn = random.nextInt(rim.spots().size());
		for (int i = 0; i < ring; i++) {
			// под каждым клубом — своя земля: на пашне у скалы пылит и то, и другое
			Rim.Spot spot = rim.spots().get((turn + (int) ((long) i * rim.spots().size() / ring)) % rim.spots().size());
			if (random.nextFloat() * 1.2f > spot.own().look.dust()) {
				continue;
			}
			boolean rises = i % 4 == 0 && power > 0.4;
			double fast = (0.15 + 0.38 * power) * Mth.nextDouble(random, 0.7, 1.15), steep = rises ? 0.14 + 0.22 * power * random.nextDouble() : Mth.nextDouble(random, 0.01, 0.05);
			puff(spot.own(), beside(spot).add(up.scale(0.2)), rim.way(spot, rises ? fast * 0.4 : fast, 0).add(up.scale(steep)), (float) ((0.38 + 0.38 * power) * grand * Mth.nextDouble(random, 0.75, 1.25)));
		}
		for (int i = 0; i < thrown; i++) {
			Rim.Spot spot = rim.spots().get(random.nextInt(rim.spots().size()));
			// из цельного вылетает только крошка, а рыхлое — комьями, под 45°
			if (spot.own().look.loose() || random.nextInt(3) == 0) {
				chip(spot.own(), beside(spot).add(up.scale(0.12)), rim.way(spot, (0.12 + 0.2 * power) * Mth.nextDouble(random, 0.35, 1.2), Mth.nextDouble(random, 0.7, 1.7)));
			}
		}

		Debris one = Materials.debris(blow.ground()), other = Materials.debris(blow.fallen());
		if (one == Debris.METAL && hard(other) || other == Debris.METAL && hard(one)) {
			int hot = room(SPARKS, sparks.size(), amount * more * (first ? 12 + 26 * power : 4 + 4 * power));
			for (int i = 0; i < hot; i++) {
				Rim.Spot spot = rim.spots().get(random.nextInt(rim.spots().size()));
				spark(beside(spot).add(up.scale(0.1)), rim.way(spot, (0.2 + 0.25 * power) * Mth.nextDouble(random, 0.4, 1.3), random.nextDouble()));
			}
		}
	}

	/** Где-то у этого места, вдоль края: иначе видны были бы сами места. */
	private Vec3 beside(Rim.Spot spot) {
		Vec3 at = spot.at().add(rim.up().cross(spot.out()).scale((random.nextDouble() - 0.5) * rim.step()));
		return walls.solid(at.add(rim.up().scale(0.2))) ? spot.at() : at;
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
			Vec3 free = under(at) ? open : new Vec3(0, 1, 0);
			Vec3 away = at.subtract(middle).normalize().add(free.scale(0.8));
			double fast = 0.06 + Math.min(piece.speed(), 60) / 20.0 * 0.17;
			Crumb crumb = Crumb.of(level, piece.what(), BlockPos.containing(at));
			AABB box = box(piece.what(), piece.pos());
			// из-под широкого клубы выходят крупнее, и нужно их меньше
			double grand = under(at) ? Math.max(rim.grand(), 1) : 1;
			int pieces = count(amount * crumb.look.pieces()), dust = count(amount * crumb.look.dust() / (grand * grand));
			for (int j = 0; j < pieces; j++) {
				Birth birth = birth(inside(ship, piece.pos(), box), away, spray(away, fast, 0.7));
				if (birth != null) {
					chip(crumb, birth.at, with.add(birth.way));
				}
			}
			for (int j = 0; j < dust; j++) {
				Birth birth = birth(inside(ship, piece.pos(), box), away, spray(away, fast * 0.6, 0.5));
				if (birth != null) {
					puff(crumb, birth.at, with.add(birth.way), (float) grand * Mth.nextFloat(random, 0.32f, 0.6f));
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
		if (random.nextDouble() >= Tuning.DUST.get() || client.options.particles().get() == ParticleStatus.MINIMAL || room(PUFFS, puffs.size(), 1) == 0 || walls.wet(at.x, at.y, at.z)) {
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

	private void chip(Crumb of, Vec3 at, Vec3 way) {
		if (random.nextDouble() >= Tuning.CHIPS.get() || of.look.pieces() == 0 || !of.common() || room(CHIPS, chips.size(), 1) == 0 || Minecraft.getInstance().gameRenderer.getMainCamera().position().distanceTo(at) > FINE * Mth.nextDouble(random, 0.6, 1)) {
			return;
		}
		Chip chip = new Chip(at.x, at.y, at.z, way.x, way.y, way.z, of, random);
		chip.light = light(at);
		chips.add(chip);
	}

	private void spark(Vec3 at, Vec3 way) {
		if (Tuning.SPARKS.get() && !walls.wet(at.x, at.y, at.z)) {
			sparks.add(new Spark(at.x, at.y, at.z, way.x, way.y, way.z, random));
		}
	}

	/** Лежит ли это место под тем, что только что упало. */
	private boolean under(Vec3 at) {
		return rim != null && time - when < LINGERS && at.closerThan(rim.middle(), rim.radius() + 8);
	}

	/** Блок ломается под тем, что в него врезалось: обломки выбирает наружу рядом, а если тесно и там — по краю упавшего. {@code null} — выхода нет. */
	private @Nullable Birth birth(Vec3 from, Vec3 away, Vec3 way) {
		Vec3 free = out(from, away);
		if (free != null) {
			return new Birth(free, way);
		}
		Rim.Spot spot = under(from) ? rim.near(from, random) : null;
		return spot == null ? null : new Birth(beside(spot).add(rim.up().scale(0.2)), rim.way(spot, way.length(), Mth.nextDouble(random, 0.4, 1.2)));
	}

	/** Ближайшее свободное место в эту сторону. {@code null} — рядом его нет. */
	private @Nullable Vec3 out(Vec3 from, Vec3 away) {
		if (!walls.solid(from)) {
			return from;
		}
		Vec3 step = away.add(random.nextGaussian() * 0.3, random.nextGaussian() * 0.3, random.nextGaussian() * 0.3).normalize().scale(SQUEEZE);
		for (int i = 0; i < CRAMPED; i++) {
			from = from.add(step);
			if (!walls.solid(from)) {
				return from;
			}
		}
		return null;
	}

	// что вокруг

	/** Свет там, где только что был целый блок, ещё не посчитан: берётся самый яркий из ближних. */
	private int light(Vec3 at) {
		int block = 0, sky = 0;
		for (int i = 0; i < 3; i++) {
			int here = lit(at.x + open.x * i, at.y + open.y * i, at.z + open.z * i);
			block = Math.max(block, LightTexture.block(here));
			sky = Math.max(sky, LightTexture.sky(here));
		}
		return LightTexture.pack(block, sky);
	}

	/** @param last сколько света было там, откуда оно прилетело: внутри блока темно, и накрытый упавшим клуб почернел бы. Меняется он не рывком. */
	private int light(double x, double y, double z, int last) {
		if (walls.solid(x, y, z)) {
			return last;
		}
		int here = lit(x, y, z);
		return LightTexture.pack(toward(LightTexture.block(last), LightTexture.block(here)), toward(LightTexture.sky(last), LightTexture.sky(here)));
	}

	private int lit(double x, double y, double z) {
		long key = cell.set(x, y, z).asLong(), known = lights.get(key);
		// перечитывают клетки вразнобой, а не все в один тик
		if (known != 0 && time - (known >>> 32) < LIT + (key & 1)) {
			return (int) known;
		}
		int now = LevelRenderer.getLightColor(level, cell);
		if (lights.size() >= CELLS) {
			lights.clear();
		}
		lights.put(key, time << 32 | now);
		return now;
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
			lights.clear();
			rim = null;
			walls = level == null ? null : new Walls(level);
		}
		if (level == null || client.isPaused() || !level.tickRateManager().runsNormally() || puffs.isEmpty() && chips.isEmpty() && sparks.isEmpty()) {
			lights.clear();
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
		puff.gather();
		// чем крупнее клуб, тем крупнее и вихри, которые его несут, а сильны они настолько, насколько он быстр
		double large = 0.9 * puff.tight, fine = 2.1 * puff.tight, slow = time * 0.013, swirl = 0.013 + 0.17 * puff.speed();
		double x = puff.x * large + slow, y = puff.y * large + slow * 0.7, z = puff.z * large - slow, x2 = puff.x * fine - slow, y2 = puff.y * fine, z2 = puff.z * fine + slow;
		double nextX = puff.x + puff.wayX + swirl * (Math.sin(z) + Math.cos(y) + 0.6 * (Math.sin(z2) + Math.cos(y2)));
		double nextY = puff.y + puff.wayY + puff.lift + swirl * 0.7 * (Math.sin(x) + Math.cos(z) + 0.6 * (Math.sin(x2) + Math.cos(z2)));
		double nextZ = puff.z + puff.wayZ + swirl * (Math.sin(y) + Math.cos(x) + 0.6 * (Math.sin(y2) + Math.cos(x2)));
		if (walls.solid(nextX, nextY, nextZ)) {
			boolean wall = walls.solid(nextX, puff.y, nextZ);
			if (wall) {
				puff.wayY += 0.45 * Math.hypot(puff.wayX, puff.wayZ);
				puff.wayX *= 0.25;
				puff.wayZ *= 0.25;
				nextX = puff.x;
				nextZ = puff.z;
				nextY = puff.y + puff.wayY;
			}
			if (!wall || walls.solid(nextX, nextY, nextZ)) {
				puff.wayY = 0;
				nextY = puff.y;
			}
			if (walls.solid(nextX, nextY, nextZ)) {
				nextX = puff.x;
				nextZ = puff.z;
			}
		}
		puff.x = nextX;
		puff.y = nextY;
		puff.z = nextZ;
		if ((puff.age + puff.kind) % 4 == 0) {
			puff.light = light(puff.x, puff.y, puff.z, puff.light);
			// в воде пыль сразу мутнеет и пропадает
			puff.age += walls.wet(puff.x, puff.y, puff.z) ? 12 : 0;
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
		if (walls.wet(chip.x, chip.y, chip.z)) {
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
		if (walls.solid(chip.x, nextY, chip.z)) {
			ClientConstruct deck = walls.hull;
			knock(chip, Math.abs(chip.wayY), moment);
			if (chip.wayY < 0) {
				double free = chip.y, stuck = nextY;
				for (int i = 0; i < 5; i++) {
					double middle = (free + stuck) / 2;
					if (walls.solid(chip.x, middle, chip.z)) {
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
		if (walls.solid(nextX, chip.y, chip.z)) {
			knock(chip, Math.abs(chip.wayX), moment);
			chip.wayX *= -bounce;
			nextX = chip.x;
			chip.knock(0.8f);
		}
		if (walls.solid(nextX, chip.y, nextZ)) {
			knock(chip, Math.abs(chip.wayZ), moment);
			chip.wayZ *= -bounce;
			nextZ = chip.z;
			chip.knock(0.8f);
		}
		chip.x = nextX;
		chip.z = nextZ;
	}

	/** Слышно каждый осколок: обо что он стукнулся, помнят {@link Walls стены}. */
	private void knock(Chip chip, double fast, double moment) {
		if (fast > QUIET) {
			Studio.get().knock(Minecraft.getInstance(), chip.of.state, 2 * Math.max(chip.wide, chip.deep), 20 * fast, walls.hit(), moment, chip.x, chip.y, chip.z);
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
			if (!walls.solid(chip.x, chip.y - chip.high - 0.06, chip.z)) {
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
		if (walls.solid(nextX, nextY, nextZ)) {
			if (walls.solid(spark.x, nextY, spark.z)) {
				spark.wayY *= -0.45;
				nextY = spark.y;
			} else {
				spark.wayX *= -0.45;
				spark.wayZ *= -0.45;
				nextX = spark.x;
				nextZ = spark.z;
			}
		}
		if (walls.wet(nextX, nextY, nextZ)) {
			return false;
		}
		spark.x = nextX;
		spark.y = nextY;
		spark.z = nextZ;
		return true;
	}
}
