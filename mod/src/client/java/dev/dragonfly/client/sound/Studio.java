package dev.dragonfly.client.sound;

import com.mojang.blaze3d.audio.SoundBuffer;
import com.mojang.logging.LogUtils;
import dev.dragonfly.Tuning;
import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Tremor;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.slf4j.Logger;

/**
 * Студия: на каждый удар собирает свой, новый звук. Из чего и как — {@link Foley}, какими голосами — {@link Records}, что с ним
 * случится по дороге к игроку — {@link Surroundings}, а готовое отдаёт игре {@link Speaker}.
 *
 * <p>Собирает она в своём потоке: на большой удар уходит до пары сотых секунды.
 */
public final class Studio {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final Studio INSTANCE = new Studio();
	/** Столько блоков звук проходит за тик. */
	private static final double SPEED = Tape.SOUND / 20;
	/** Больше стольких звуков своей очереди не ждут: самый старый уже опоздал и пропадает. */
	private static final int WAITING = 24;
	/** Осколки: докуда их слышно, блоков, сколько их звучит за тик и сколько разных веществ хрустит разом. */
	private static final int RATTLES = 28, KNOCKS = 48, VOICES = 4;
	/** Из одного места звучат осколки, до которых друг от друга не больше двух в такой степени блоков. */
	private static final int TOGETHER = 4;
	/** Осколок тише этого не слышен. */
	private static final double FAINT = 0.004;
	/** Из настроек удар слышно так, будто он в стольких блоках, а кругом чистое поле или пещера: её стены отвечают порознь, потом все вместе. */
	private static final double BESIDE = 8;
	private static final Room.Echo CAVE = new Room.Echo(new double[] {0.021, 0.034, 0.052, 0.087, 0.131}, new double[] {0.42, 0.33, 0.27, 0.2, 0.13}, 14, 1.9, 0.55);
	/** Мод, который сам считает эхо и стены для каждого звука: второй раз этого не нужно. */
	private static final boolean ROOMS = !FabricLoader.getInstance().isModLoaded("sound_physics_remastered");

	/** Осколок стукнулся. {@code loud} — насколько громко, {@code moment} — на какой доле тика, {@code deaf} — о мягкое. */
	private record Knock(Records.Whose whose, double size, double loud, boolean deaf, double moment, Vec3 at) {
	}

	private final ThreadPoolExecutor hands = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WAITING), work -> {
		Thread thread = new Thread(work, "Dragon Fly sound");
		thread.setDaemon(true);
		return thread;
	}, new ThreadPoolExecutor.DiscardOldestPolicy());
	private final Speaker speaker = new Speaker();
	private final Long2ObjectOpenHashMap<List<Knock>> knocks = new Long2ObjectOpenHashMap<>();
	/** Осколки на островке в настройках. */
	private final List<Knock> shown = new ArrayList<>();
	private @Nullable Records records;
	private @Nullable Surroundings around;
	private @Nullable ClientLevel level;

	private Studio() {
	}

	public static Studio get() {
		return INSTANCE;
	}

	/** Запись, которую собрали здесь; {@code null} — такой нет. */
	public @Nullable CompletableFuture<SoundBuffer> made(Identifier path) {
		return speaker.made(path);
	}

	/** Звук игры перезапускается, и записи её могли смениться. */
	public void forget() {
		speaker.forget();
		records = null;
	}

	public void tick(Minecraft client) {
		if (level != client.level) {
			level = client.level;
			knocks.clear();
			around = null;
			hands.getQueue().clear();
		}
		if (client.isPaused()) {
			return;
		}
		if (records == null && level != null && !ClientConstructs.of(level).all().isEmpty()) {
			around = new Surroundings(level, client.gameRenderer.getMainCamera().position(), speaker.time());
			warm(client);
		}
		speaker.tick(client.getSoundManager());
		if (!knocks.isEmpty()) {
			knocks.values().forEach(all -> patter(client, all));
			knocks.clear();
		}
	}

	private Records records(Minecraft client) {
		if (records == null) {
			records = new Records(client.getSoundManager());
		}
		return records;
	}

	/** Первый удар не должен опоздать: к нему всё уже прочитано и разогрето. */
	public void warm(Minecraft client) {
		if (records != null) {
			return;
		}
		Records records = records(client);
		List<Records.Whose> common = Stream.of(Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.OAK_PLANKS, Blocks.SAND, Blocks.GRAVEL, Blocks.DEEPSLATE, Blocks.GLASS, Blocks.IRON_BLOCK,
				Blocks.OAK_LEAVES, Blocks.SNOW_BLOCK, Blocks.WHITE_WOOL, Blocks.ICE).map(block -> records.whose(client.getSoundManager(), block.defaultBlockState())).toList();
		hands.execute(() -> {
			Voice stone = records.voice(common.getFirst());
			for (int i = 0; i < 6; i++) {
				Random random = new Random(i);
				Blow blow = new Blow(1e7, 1e5);
				Tape top = Foley.strike(blow, stone, stone, random), low = Foley.thump(blow, records.depth(), 0, random);
				new Way(20, 0, new Room(Room.Echo.NONE, i % 2 == 0, random)).carry(top, low);
				top.master();
			}
			read(records, common.iterator());
		});
	}

	/** Читает голоса по одному: настоящему звуку ждать приходится не больше одного. */
	private void read(Records records, Iterator<Records.Whose> rest) {
		if (rest.hasNext()) {
			records.voice(rest.next());
			hands.execute(() -> read(records, rest));
		}
	}

	// звуки

	/** Одно ударилось о другое. */
	public void strike(Minecraft client, QuakePayload payload, Tremor tremor) {
		make(client, payload.at(), true, payload.energy() >= Tremor.LEAST, hit(client, payload, tremor));
	}

	private Work hit(Minecraft client, QuakePayload payload, Tremor tremor) {
		Records records = records(client);
		Records.Whose ground = records.whose(client.getSoundManager(), payload.ground()), fallen = records.whose(client.getSoundManager(), payload.fallen());
		Blow blow = new Blow(payload.energy(), payload.mass());
		String name = "impact." + (ground.kind() == Debris.NOTHING ? fallen : ground).kind().getSerializedName() + ".hit";
		boolean heavy = payload.energy() >= Tremor.LEAST;
		return (random, stage) -> {
			Voice one = records.voice(ground), other = records.voice(fallen);
			double soft = Foley.soft(one, other);
			Tape dry = Foley.strike(blow, one, other, random), under = Foley.thump(blow, records.depth(), soft, random);
			double much = Foley.top(blow, soft) / dry.loud(), deep = Foley.low(blow) / under.level();
			Tape top = stage.tape(dry, much), low = stage.tape(under, deep);
			stage.way.carry(top, low);
			if (heavy) {
				// низ уходит дальше верха, поэтому он — отдельный звук
				stage.play("impact.boom", null, low, tremor.loud(), tremor.rumbles());
				dry.add(under, 0, deep / much);
				stage.answer(dry, much, tremor.loud(), tremor.carries(), random);
			} else {
				top.add(low, 0, 1);
			}
			stage.play(name, "subtitles.dragonfly.impact", top, tremor.loud(), tremor.carries());
		};
	}

	/** Сломались блоки: хрустит каждый своим голосом. */
	public void crush(Minecraft client, RubblePayload payload, Vec3 at) {
		Work work = crunch(client, payload);
		if (work != null) {
			make(client, at, true, false, work);
		}
	}

	private @Nullable Work crunch(Minecraft client, RubblePayload payload) {
		Records records = records(client);
		Map<Records.Whose, Integer> many = new HashMap<>();
		payload.pieces().forEach(piece -> many.merge(records.whose(client.getSoundManager(), piece.what()), payload.each(), Integer::sum));
		List<Map.Entry<Records.Whose, Integer>> most = many.entrySet().stream().filter(one -> one.getKey().kind() != Debris.NOTHING)
				.sorted(Map.Entry.<Records.Whose, Integer>comparingByValue().reversed()).limit(VOICES).toList();
		if (most.isEmpty()) {
			return null;
		}
		int all = most.stream().mapToInt(Map.Entry::getValue).sum();
		return (random, stage) -> {
			Tape dry = new Tape(2.2);
			for (Map.Entry<Records.Whose, Integer> one : most) {
				Voice voice = records.voice(one.getKey());
				if (!voice.silent()) {
					Foley.crush(dry, voice, one.getValue(), 0.05 * random.nextDouble(), Math.sqrt(one.getValue() / (double) all), random);
				}
			}
			Tape top = stage.tape(dry, Foley.crushed(all) / dry.loud());
			stage.way.carry(top, new Tape(0));
			stage.play("impact." + most.getFirst().getKey().kind().getSerializedName() + ".debris", "subtitles.dragonfly.debris", top, 1, crushes(all));
		};
	}

	/** Докуда слышен хруст стольких блоков. */
	public static double crushes(int blocks) {
		return Math.min(24 * Math.pow(blocks, 0.25), 128);
	}

	/**
	 * Осколок обо что-то стукнулся.
	 *
	 * @param size   его ширина, блоков
	 * @param speed  блоков в секунду
	 * @param on     обо что
	 * @param moment на какой доле тика
	 */
	public void knock(Minecraft client, BlockState of, double size, double speed, BlockState on, double moment, double x, double y, double z) {
		Vec3 at = new Vec3(x, y, z);
		double far = client.gameRenderer.getMainCamera().position().distanceTo(at);
		if (far > RATTLES) {
			return;
		}
		Knock knock = knock(client, of, size, speed, on, moment, at);
		if (knock.loud * (1 - far / RATTLES) > FAINT) {
			long cell = BlockPos.containing(at).asLong() & BlockPos.asLong(-1 << TOGETHER, -1 << TOGETHER, -1 << TOGETHER);
			knocks.computeIfAbsent(cell, key -> new ArrayList<>()).add(knock);
		}
	}

	private Knock knock(Minecraft client, BlockState of, double size, double speed, BlockState on, double moment, Vec3 at) {
		Records.Whose whose = records(client).whose(client.getSoundManager(), of);
		return new Knock(whose, size, Foley.knock(Records.heavy(whose.kind()), size, speed), Records.hard(Materials.debris(on)) < 0.4, moment, at);
	}

	/** Всё, что стукнуло рядом за один тик, звучит вместе. */
	private void patter(Minecraft client, List<Knock> all) {
		Vec3 at = Vec3.ZERO;
		double sum = 0;
		for (Knock one : all) {
			at = at.add(one.at.scale(one.loud));
			sum += one.loud;
		}
		make(client, at.scale(1 / sum), false, false, rattle(client, all));
	}

	private Work rattle(Minecraft client, List<Knock> all) {
		Records records = records(client);
		List<Knock> heard = all.stream().sorted(Comparator.comparingDouble(Knock::loud).reversed()).limit(KNOCKS).toList();
		return (random, stage) -> {
			Tape hard = new Tape(0.6), soft = new Tape(0.6);
			for (Knock one : heard) {
				Voice voice = records.voice(one.whose);
				if (!voice.silent()) {
					Foley.scrap(one.deaf ? soft : hard, voice, 0.05 * one.moment, one.loud, one.size, random);
				}
			}
			// о мягкое осколок стучит глухо
			hard.add(soft.low(1600), 0, 0.8);
			Tape top = stage.tape(hard.high(260), Foley.BIT);
			stage.way.carry(top, new Tape(0));
			stage.play("impact." + heard.getFirst().whose.kind().getSerializedName() + ".bits", null, top, 1, RATTLES);
		};
	}

	// из настроек: мира вокруг нет, а услышать, что получится, надо

	/** @param cave отвечает ли удару пещера */
	public void show(Minecraft client, QuakePayload payload, boolean cave) {
		aside(cave, hit(client, payload, new Tremor(payload.energy(), payload.mass())));
	}

	public void show(Minecraft client, RubblePayload payload) {
		Work work = crunch(client, payload);
		if (work != null) {
			aside(false, work);
		}
	}

	/** Осколок на островке стукнулся; прозвучат они разом, см. {@link #showKnocks}. */
	public void showKnock(Minecraft client, BlockState of, double size, double speed, BlockState on, double moment) {
		Knock knock = knock(client, of, size, speed, on, moment, Vec3.ZERO);
		if (knock.loud * (1 - BESIDE / RATTLES) > FAINT) {
			shown.add(knock);
		}
	}

	public void showKnocks(Minecraft client) {
		if (!shown.isEmpty()) {
			aside(false, rattle(client, shown));
			shown.clear();
		}
	}

	private void aside(boolean cave, Work work) {
		if (Tuning.VOLUME.get() > 0) {
			collect(ThreadLocalRandom.current().nextLong(), work, random -> new Stage(null, null, Vec3.ZERO, speaker.time(), new Way(BESIDE, 0, cave && Tuning.ECHO.get() ? new Room(CAVE, true, random) : null), List.of()));
		}
	}

	// как это делается

	private interface Work {
		void make(Random random, Stage stage);
	}

	/**
	 * Готовит всё, что для звука нужно узнать у мира, и отдаёт его собирать.
	 *
	 * @param rings   долгий: ему нужен весь отзвук, а короткому стуку хватает его начала
	 * @param answers настолько громкий, что откликнутся и дальние склоны
	 */
	private void make(Minecraft client, Vec3 at, boolean rings, boolean answers, Work work) {
		ClientLevel level = client.level;
		if (level == null || Tuning.VOLUME.get() == 0) {
			return;
		}
		boolean echo = Tuning.ECHO.get(), rooms = ROOMS && echo;
		Vec3 ear = client.gameRenderer.getMainCamera().position();
		if (around == null || !around.fits(ear, speaker.time())) {
			around = new Surroundings(level, ear, speaker.time());
		}
		double far = ear.distanceTo(at), through = rooms ? Surroundings.through(level, ear, at) : 0;
		Surroundings.Answers heard = around.answers(at, answers && echo);
		long seed = level.getRandom().nextLong();
		double now = speaker.time() + far / SPEED;
		collect(seed, work, random -> {
			Room room = rooms && (rings || heard.echo().late() > 0.15) ? new Room(heard.echo(), rings, random) : null;
			return new Stage(level, at, ear, now, new Way(far, through, room), heard.slopes());
		});
	}

	private void collect(long seed, Work work, Function<Random, Stage> stage) {
		hands.execute(() -> {
			try {
				Random random = new Random(seed);
				work.make(random, stage.apply(random));
			} catch (RuntimeException broken) {
				LOGGER.error("Can't make a sound", broken);
			}
		});
	}

	/** Место, где звук прозвучит, и всё, что с ним случится по дороге оттуда. {@code when} — в какой тик он дойдёт. Нет места — звук из настроек. */
	private final class Stage {
		/** Дальний склон отвечает из такой дали от игрока, а слышно его как будто за столько: так сторона есть, а громкость своя. */
		private static final double ASIDE = 12, OVER = 48;
		/** Громче, чем в жизни: за осколками его иначе не расслышать. */
		private static final double CLEAR = 2.5;

		private final @Nullable ClientLevel level;
		private final @Nullable Vec3 at;
		private final Vec3 ear;
		private final double when;
		private final List<Surroundings.Slope> slopes;
		final Way way;

		Stage(@Nullable ClientLevel level, @Nullable Vec3 at, Vec3 ear, double when, Way way, List<Surroundings.Slope> slopes) {
			this.level = level;
			this.at = at;
			this.ear = ear;
			this.when = when;
			this.way = way;
			this.slopes = slopes;
		}

		/** Начинается звук не ровно с тиком: остаток — тишина в его начале. */
		private static double lead(double when) {
			return (when - Math.floor(when)) / 20;
		}

		/** Перекладывает звук на дорожку, где хватит места и отзвуку. */
		Tape tape(Tape dry, double gain) {
			double lead = lead(when);
			Tape tape = new Tape(lead + dry.seconds() + (way.room() == null ? 0 : way.room().lasts) + 0.02, dry.rate);
			tape.add(dry, lead, gain);
			return tape;
		}

		void play(String name, @Nullable String subtitle, Tape tape, double volume, double range) {
			play(name, subtitle, tape, when, at, volume, range);
		}

		/** Отвечают дальние склоны: каждый со своей стороны и в своё время. */
		void answer(Tape dry, double gain, double volume, double range, Random random) {
			for (Surroundings.Slope slope : slopes) {
				double later = when + 20 * slope.later()[0], here = CLEAR * volume * Math.max(1 - way.far() / range, 0) / (1 - ASIDE / OVER);
				Tape tape = new Tape(lead(later) + dry.seconds() + slope.later()[slope.later().length - 1] - slope.later()[0] + 0.1);
				for (int i = 0; i < slope.later().length; i++) {
					tape.add(dry, lead(later) + slope.later()[i] - slope.later()[0], gain * here * slope.gains()[i]);
				}
				tape.smear(random).low(Math.max(5000 * Math.exp(-slope.far() / 90), 300));
				play("impact.echo", null, tape, later, ear.add(slope.way().scale(ASIDE)), 1, OVER);
			}
		}

		private void play(String name, @Nullable String subtitle, Tape tape, double when, @Nullable Vec3 at, double volume, double range) {
			short[] data = tape.master();
			if (data.length == 0) {
				return;
			}
			ByteBuffer bytes = BufferUtils.createByteBuffer(data.length * 2);
			bytes.asShortBuffer().put(data);
			Minecraft client = Minecraft.getInstance();
			client.execute(() -> {
				if (at == null) {
					speaker.play(name, subtitle, bytes, tape.rate, (int) when, null, volume * Math.max(1 - way.far() / range, 0), range);
				} else if (client.level == level) {
					speaker.play(name, subtitle, bytes, tape.rate, (int) when, at, volume, range);
				}
			});
		}
	}
}
