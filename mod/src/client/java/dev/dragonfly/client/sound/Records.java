package dev.dragonfly.client.sound;

import com.mojang.logging.LogUtils;
import dev.dragonfly.block.Debris;
import dev.dragonfly.block.Materials;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Голоса блоков из записей, которые сейчас стоят в игре. Каким голосом говорит блок, решает его {@link SoundType}, поэтому
 * свой голос есть и у блоков из чужих модов, а с ресурс-паком он меняется вместе со всей игрой.
 */
final class Records {
	private static final Logger LOGGER = LogUtils.getLogger();
	/** Записи длиннее скольких секунд — это уже не стук: у аметиста, например, это перезвон. */
	private static final double LONG = 1.5;

	/**
	 * Чего не говорит о себе сам голос.
	 *
	 * @param nature какое оно на удар
	 * @param heavy во сколько раз его осколок стучит сильнее каменного
	 * @param plain чем оно звучит, если у самого блока записей нет
	 * @param pitch во сколько раз выше
	 * @param rough во что оно крошится: записи, родственные ему
	 */
	private record Kind(Voice.Nature nature, double heavy, SoundType plain, double pitch, String... rough) {
	}

	private static final Map<Debris, Kind> KINDS = new EnumMap<>(Debris.class);

	static {
		KINDS.put(Debris.STONE, new Kind(solid(0.95), 1, SoundType.STONE, 1, "block.gravel.break", "block.deepslate.break", "block.pointed_dripstone.land", "block.tuff.break"));
		KINDS.put(Debris.GRAVEL, new Kind(loose(0.5, 0.6), 0.9, SoundType.GRAVEL, 1, "block.suspicious_gravel.break"));
		KINDS.put(Debris.SOIL, new Kind(loose(0.25, 0.8), 0.6, SoundType.GRAVEL, 1, "block.rooted_dirt.break", "block.wet_grass.break"));
		KINDS.put(Debris.SAND, new Kind(loose(0.2, 1), 0.3, SoundType.SAND, 0.85, "block.suspicious_sand.break"));
		KINDS.put(Debris.WOOD, new Kind(solid(0.6), 0.5, SoundType.WOOD, 1, "entity.zombie.break_wooden_door", "item.shield.break", "block.mangrove_roots.break", "block.scaffolding.break"));
		KINDS.put(Debris.METAL, new Kind(new Voice.Nature(1, 0, false), 1.6, SoundType.IRON, 1, "block.vault.break", "block.lantern.break", "block.heavy_core.break", "block.chain.break", "entity.zombie.attack_iron_door"));
		KINDS.put(Debris.GLASS, new Kind(solid(1), 0.9, SoundType.GLASS, 1));
		KINDS.put(Debris.ICE, new Kind(solid(0.9), 0.8, SoundType.GLASS, 0.72, "block.calcite.break", "block.pointed_dripstone.land"));
		KINDS.put(Debris.SNOW, new Kind(loose(0.15, 1), 0.1, SoundType.SNOW, 1, "block.powder_snow.break"));
		KINDS.put(Debris.CLOTH, new Kind(solid(0.1), 0.05, SoundType.WOOL, 1));
		KINDS.put(Debris.LEAVES, new Kind(loose(0.15, 1), 0.08, SoundType.GRASS, 1, "block.mangrove_roots.break"));
		KINDS.put(Debris.JELLY, new Kind(solid(0.1), 0.6, SoundType.SLIME_BLOCK, 1));
	}

	private static Voice.Nature solid(double hard) {
		return new Voice.Nature(hard, 0, true);
	}

	private static Voice.Nature loose(double hard, double loose) {
		return new Voice.Nature(hard, loose, true);
	}

	/** @param pitch во сколько раз выше её велено играть */
	private record File(Identifier path, double pitch) {
	}

	/** Чей это голос. Сами записи читают уже не в потоке игры. */
	record Whose(Debris kind, @Nullable SoundType type) {
	}

	private record Files(List<File> strong, List<File> light, List<File> rough, double pitch) {
	}

	private final Map<Whose, Files> files = new ConcurrentHashMap<>();
	/** Простые голоса веществ: ими говорит блок, у которого своих записей нет или это перезвон. */
	private final Map<Debris, Files> plain = new EnumMap<>(Debris.class);
	private final Map<Whose, Voice> voices = new HashMap<>();
	private final Map<Identifier, List<Take>> takes = new HashMap<>();
	private final List<File> thumps, roars;
	private Foley.@Nullable Depth depth;

	/** Зовут его в потоке игры, а читает записи он, когда попросят. */
	Records(SoundManager sounds) {
		thumps = files(sounds, "entity.ravager.step", "entity.iron_golem.step", "entity.horse.land");
		roars = files(sounds, "entity.generic.explode", "item.mace.smash_ground_heavy");
		KINDS.forEach((debris, kind) -> plain.put(debris, files(sounds, kind.plain, kind)));
	}

	static double hard(Debris kind) {
		Kind own = KINDS.get(kind);
		return own == null ? 1 : own.nature.hard();
	}

	static double heavy(Debris kind) {
		Kind own = KINDS.get(kind);
		return own == null ? 0 : own.heavy;
	}

	/** Находит, какие записи понадобятся. Только в потоке игры. */
	Whose whose(SoundManager sounds, BlockState state) {
		Debris debris = state.isAir() ? Debris.NOTHING : Materials.debris(state);
		if (debris == Debris.NOTHING) {
			return new Whose(debris, null);
		}
		Whose whose = new Whose(debris, state.getSoundType());
		// «металл» игры — это камень, только выше
		files.computeIfAbsent(whose, key -> files(sounds, whose.type == SoundType.METAL ? SoundType.IRON : whose.type, KINDS.get(debris)));
		return whose;
	}

	private static Files files(SoundManager sounds, SoundType type, Kind kind) {
		List<File> strong = files(sounds, name(type.getBreakSound())), light = new ArrayList<>(files(sounds, name(type.getPlaceSound()), name(type.getFallSound())));
		// по стеклу и льду в игре стучат камнем
		if (kind.plain == SoundType.GLASS) {
			light.clear();
		}
		return new Files(strong, light, files(sounds, kind.rough), type.getPitch() * kind.pitch);
	}

	private static String name(SoundEvent event) {
		return event.location().toString();
	}

	/** Записей у звука бывает много, и какая зазвучит, решает случай: спрашивают, пока не перестанут попадаться новые. */
	private static List<File> files(SoundManager sounds, String... names) {
		Map<Identifier, File> found = new LinkedHashMap<>();
		RandomSource random = RandomSource.create();
		for (String name : names) {
			WeighedSoundEvents events = sounds.getSoundEvent(Identifier.parse(name));
			for (int idle = 0; events != null && idle < 16; idle++) {
				Sound sound = events.getSound(random);
				if (sound != SoundManager.EMPTY_SOUND && sound != SoundManager.INTENTIONALLY_EMPTY_SOUND
						&& found.putIfAbsent(sound.getPath(), new File(sound.getPath(), sound.getPitch().sample(random))) == null) {
					idle = 0;
				}
			}
		}
		return List.copyOf(found.values());
	}

	// уже в своём потоке

	Voice voice(Whose whose) {
		Voice ready = voices.get(whose);
		if (ready == null) {
			ready = whose.type == null ? Voice.NONE : voice(files.get(whose), whose.kind);
			if (ready.silent() && whose.type != null) {
				ready = voice(plain.get(whose.kind), whose.kind);
			}
			voices.put(whose, ready);
		}
		return ready;
	}

	private Voice voice(Files own, Debris kind) {
		return Voice.of(read(own.strong), read(own.light), read(own.rough), own.pitch, KINDS.get(kind).nature);
	}

	Foley.Depth depth() {
		if (depth == null) {
			depth = new Foley.Depth(read(thumps), readLong(roars));
		}
		return depth;
	}

	private List<Take> read(List<File> files) {
		return readLong(files).stream().filter(take -> take.data.length / take.rate < LONG).toList();
	}

	private List<Take> readLong(List<File> files) {
		return files.stream().flatMap(file -> takes.computeIfAbsent(file.path, path -> read(file)).stream()).toList();
	}

	private static List<Take> read(File file) {
		try (InputStream input = Minecraft.getInstance().getResourceManager().open(file.path); JOrbisAudioStream stream = new JOrbisAudioStream(input)) {
			ByteBuffer bytes = stream.readAll();
			int channels = stream.getFormat().getChannels();
			float[] data = new float[bytes.remaining() / 2 / channels];
			for (int i = 0; i < data.length * channels; i++) {
				data[i / channels] += bytes.getShort() / 32768f / channels;
			}
			Take take = Take.of(data, stream.getFormat().getSampleRate() * file.pitch);
			return take == null ? List.of() : List.of(take);
		} catch (IOException | RuntimeException broken) {
			LOGGER.warn("Can't read the recording {}", file.path, broken);
			return List.of();
		}
	}
}
