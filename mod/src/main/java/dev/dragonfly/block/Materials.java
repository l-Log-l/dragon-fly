package dev.dragonfly.block;

import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.DragonFly;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.StrictJsonParser;
import net.minecraft.util.StringRepresentable;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Из чего сделаны блоки: {@code data/<мод>/dragonfly/materials/*.json}, один файл — один материал. Блоки игры названы там все до
 * одного. Блок мода, о котором никто не написал, узнаётся по приметам: звуку шагов, инструменту нотного блока на нём, инструменту,
 * которым его добывают.
 */
public final class Materials extends SimpleJsonResourceReloadListener<Materials.Sheet> {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/materials");
	/** Во сколько раз легче своего контура неизвестный блок, сквозь который можно пройти. */
	private static final float THIN = 0.1f;
	/** Вещество такой прочности и больше не ломается никогда, какую бы долю блока ни занимало. */
	static final float FOREVER = 1e9f;
	/** Блок, о котором ничего не понять. */
	private static final Made UNKNOWN = new Made(new Material(1000, 0.6f, 0, 0, 300, Optional.empty()), 1, false);

	private static volatile List<Sheet> sheets = List.of();
	private static volatile Known known = new Known(Map.of(), new Signs(), new Signs());

	/**
	 * Вещество.
	 *
	 * @param density  кг в целом блоке
	 * @param friction трение; у пары блоков — меньшее из двух
	 * @param bounce   доля скорости, которую возвращает удар; у пары — большая
	 * @param stick    кПа, с которыми держит то, что коснулось; у пары — большее. {@code -1} — к такому не липнет ничего
	 * @param strength кДж, которые поглощает целый блок, разрушаясь; {@code 1e9} и больше — не ломается никогда
	 * @param debris   на что он при этом рассыпается; не сказано — видно по самому блоку
	 */
	public record Material(float density, float friction, float bounce, float stick, float strength, Optional<Debris> debris) {
		static final MapCodec<Material> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
				ExtraCodecs.NON_NEGATIVE_FLOAT.fieldOf("density").forGetter(Material::density),
				ExtraCodecs.NON_NEGATIVE_FLOAT.fieldOf("friction").forGetter(Material::friction),
				Codec.floatRange(0, 1).optionalFieldOf("bounce", 0f).forGetter(Material::bounce),
				Codec.floatRange(-1, Float.MAX_VALUE).optionalFieldOf("stick", 0f).forGetter(Material::stick),
				ExtraCodecs.NON_NEGATIVE_FLOAT.fieldOf("strength").forGetter(Material::strength),
				Debris.CODEC.optionalFieldOf("debris").forGetter(Material::debris)
		).apply(i, Material::new));
	}

	/**
	 * Из чего блок.
	 *
	 * @param fill  какую долю его контура занимает материал
	 * @param named назван ли он в датапаке; иначе узнан по приметам или не узнан
	 */
	public record Made(Material material, float fill, boolean named) {
	}

	/** Блоки, внутри которых пусто. */
	record Hollow(float fill, List<String> blocks) {
		static final Codec<Hollow> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.floatRange(0, 1).fieldOf("fill").forGetter(Hollow::fill),
				Codec.STRING.listOf().fieldOf("blocks").forGetter(Hollow::blocks)
		).apply(i, Hollow::new));
	}

	/**
	 * Файл материала.
	 *
	 * @param blocks      имена блоков и теги; имя важнее тега
	 * @param passable    приметы — о блоках, сквозь которые можно пройти: растениях
	 * @param sounds      приметы неназванных блоков, от верной к сомнительной: звук шагов,
	 * @param instruments инструмент нотного блока,
	 * @param tools       тег тех, кого добывают одним инструментом
	 */
	public record Sheet(Material material, float fill, List<String> blocks, List<Hollow> hollow, boolean passable, List<Identifier> sounds,
			List<NoteBlockInstrument> instruments, List<TagKey<Block>> tools) {
		public static final Codec<Sheet> CODEC = RecordCodecBuilder.create(i -> i.group(
				Material.CODEC.forGetter(Sheet::material),
				Codec.floatRange(0, 1).optionalFieldOf("fill", 1f).forGetter(Sheet::fill),
				Codec.STRING.listOf().optionalFieldOf("blocks", List.of()).forGetter(Sheet::blocks),
				Hollow.CODEC.listOf().optionalFieldOf("hollow", List.of()).forGetter(Sheet::hollow),
				Codec.BOOL.optionalFieldOf("passable", false).forGetter(Sheet::passable),
				Identifier.CODEC.listOf().optionalFieldOf("sounds", List.of()).forGetter(Sheet::sounds),
				StringRepresentable.fromEnum(NoteBlockInstrument::values).listOf().optionalFieldOf("instruments", List.of()).forGetter(Sheet::instruments),
				TagKey.hashedCodec(Registries.BLOCK).listOf().optionalFieldOf("tools", List.of()).forGetter(Sheet::tools)
		).apply(i, Sheet::new));
	}

	/** Приметы материалов. */
	private record Signs(Map<Identifier, Made> sounds, Map<NoteBlockInstrument, Made> instruments, Map<TagKey<Block>, Made> tools) {
		Signs() {
			this(new HashMap<>(), new EnumMap<>(NoteBlockInstrument.class), new LinkedHashMap<>());
		}

		Made of(BlockState state) {
			Made made = sounds.get(state.getSoundType().getStepSound().location());
			if (made == null) {
				made = instruments.get(state.instrument());
			}
			if (made == null) {
				made = tools.entrySet().stream().filter(tool -> state.is(tool.getKey())).map(Map.Entry::getValue).findFirst().orElse(null);
			}
			return made;
		}
	}

	private record Known(Map<Block, Made> blocks, Signs firm, Signs passable) {
	}

	public Materials() {
		super(Sheet.CODEC, FileToIdConverter.json("dragonfly/materials"));
	}

	@Override
	protected void apply(Map<Identifier, Sheet> files, ResourceManager manager, ProfilerFiller profiler) {
		// сначала материалы самого мода, потом остальные по имени: сказанное позже важнее
		sheets = files.entrySet().stream()
				.sorted(Map.Entry.comparingByKey((a, b) -> {
					boolean ours = a.getNamespace().equals("dragonfly"), theirs = b.getNamespace().equals("dragonfly");
					return ours == theirs ? a.compareTo(b) : ours ? -1 : 1;
				}))
				.map(Map.Entry::getValue).toList();
	}

	/** То, что прочитано из датапаков: это и уходит игрокам. */
	public static List<Sheet> sheets() {
		return sheets;
	}

	/** Игрок зашёл на сервер, и блоки там сделаны из этого. */
	public static void accept(List<Sheet> theirs) {
		sheets = List.copyOf(theirs);
		resolve();
		BlockTraits.forget();
	}

	/**
	 * В главном меню датапаков ещё нет, а островку в настройках уже надо знать, что сколько весит и что бьётся: ему хватит материалов самого мода.
	 * Как только мир откроется, их сменят настоящие.
	 */
	public static void prepare() {
		if (!sheets.isEmpty()) {
			return;
		}
		Path folder = FabricLoader.getInstance().getModContainer(DragonFly.ID).flatMap(mod -> mod.findPath("data/dragonfly/dragonfly/materials")).orElseThrow();
		List<Sheet> own = new ArrayList<>();
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : files.sorted().toList()) {
				try (Reader text = Files.newBufferedReader(file)) {
					own.add(Sheet.CODEC.parse(JsonOps.INSTANCE, StrictJsonParser.parse(text)).getOrThrow());
				}
			}
		} catch (IOException broken) {
			throw new UncheckedIOException(broken);
		}
		accept(own);
	}

	/** Раскладывает материалы по блокам. Звать, когда теги уже на месте. */
	public static void resolve() {
		Known fresh = new Known(new Reference2ObjectOpenHashMap<>(), new Signs(), new Signs());
		// имя важнее тега, в каком бы файле оно ни стояло
		for (boolean tags : new boolean[] {true, false}) {
			for (Sheet sheet : sheets) {
				name(fresh.blocks, sheet.blocks, new Made(sheet.material, sheet.fill, true), tags);
				for (Hollow hollow : sheet.hollow) {
					name(fresh.blocks, hollow.blocks, new Made(sheet.material, hollow.fill, true), tags);
				}
			}
		}
		for (Sheet sheet : sheets) {
			Signs signs = sheet.passable ? fresh.passable : fresh.firm;
			Made made = new Made(sheet.material, sheet.fill, false);
			sheet.sounds.forEach(sound -> signs.sounds.put(sound, made));
			sheet.instruments.forEach(instrument -> signs.instruments.put(instrument, made));
			sheet.tools.forEach(tool -> signs.tools.put(tool, made));
		}
		known = fresh;
	}

	private static void name(Map<Block, Made> blocks, List<String> names, Made made, boolean tags) {
		for (String name : names) {
			boolean tag = name.startsWith("#");
			if (tag != tags) {
				continue;
			}
			Identifier id = Identifier.tryParse(tag ? name.substring(1) : name);
			if (id == null) {
				LOG.warn("Непонятное имя блока «{}»", name);
			} else if (tag) {
				for (Holder<Block> block : BuiltInRegistries.BLOCK.getTagOrEmpty(TagKey.create(Registries.BLOCK, id))) {
					blocks.put(block.value(), made);
				}
			} else {
				// блока может не быть: материал написан для мода, который не установлен
				BuiltInRegistries.BLOCK.getOptional(id).ifPresent(block -> blocks.put(block, made));
			}
		}
	}

	/** На что рассыпается этот блок. */
	public static Debris debris(BlockState state) {
		return state.isAir() || state.liquid() ? Debris.NOTHING : of(state, !state.blocksMotion()).material.debris.orElseGet(() -> Debris.guess(state));
	}

	/** @param passable сквозь блок можно пройти */
	public static Made of(BlockState state, boolean passable) {
		Known all = known;
		Made made = all.blocks.get(state.getBlock());
		if (made != null) {
			return made;
		}
		if (!passable) {
			made = all.firm.of(state);
			return made != null ? made : UNKNOWN;
		}
		made = all.passable.of(state);
		if (made == null) {
			made = all.firm.of(state);
		}
		return made == null ? new Made(UNKNOWN.material, THIN, false) : new Made(made.material, Math.min(made.fill, THIN), false);
	}
}
