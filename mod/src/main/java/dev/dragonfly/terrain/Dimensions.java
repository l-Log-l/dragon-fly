package dev.dragonfly.terrain;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.block.Named;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Каково кораблям в этом измерении: {@code data/<мод>/dragonfly/dimensions/*.json}. О ком молчат, там всё как в Верхнем мире. Говорят несколько
 * файлов — у каждой мерки прав последний.
 *
 * <pre>{@code
 * { "dimensions": "minecraft:the_end", "gravity": 0.1, "air": 0, "wind": [3, 0, 0] }
 * }</pre>
 */
public final class Dimensions extends SimpleJsonResourceReloadListener<Dimensions.Rule> {
	/** Воздух у моря, кг в блоке, и какую его долю теряет каждый блок высоты. */
	public static final float AIR = 1.225f, THINNING = 0.00012f;
	private static final Climate USUAL = new Climate(1, 1, THINNING, Vec3.ZERO);
	private static volatile Map<Identifier, Climate> known = Map.of();

	/**
	 * @param gravity  во сколько раз тяготение сильнее обычного; меньше нуля — тянет вверх
	 * @param air      во сколько раз воздух плотнее обычного; 0 — пустота
	 * @param thinning какую долю плотности теряет каждый блок высоты
	 * @param wind     постоянный ветер, блоков в секунду
	 */
	public record Climate(double gravity, double air, double thinning, Vec3 wind) {
	}

	/** Что сказано в файле. */
	public record Rule(List<Identifier> dimensions, Optional<Double> gravity, Optional<Double> air, Optional<Double> thinning, Optional<Vec3> wind) {
		private static final Codec<Vec3> WIND = Vec3.CODEC.validate(wind -> wind.length() <= 1000 ? com.mojang.serialization.DataResult.success(wind)
				: com.mojang.serialization.DataResult.error(() -> "Ветер быстрее тысячи блоков в секунду"));
		static final Codec<Rule> CODEC = RecordCodecBuilder.create(i -> i.group(
				ExtraCodecs.compactListCodec(Identifier.CODEC).fieldOf("dimensions").forGetter(Rule::dimensions),
				Codec.doubleRange(-10, 10).optionalFieldOf("gravity").forGetter(Rule::gravity),
				Codec.doubleRange(0, 100).optionalFieldOf("air").forGetter(Rule::air),
				Codec.doubleRange(0, 1).optionalFieldOf("thinning").forGetter(Rule::thinning),
				WIND.optionalFieldOf("wind").forGetter(Rule::wind)
		).apply(i, Rule::new));

		private Climate over(Climate was) {
			return new Climate(gravity.orElse(was.gravity), air.orElse(was.air), thinning.orElse(was.thinning), wind.orElse(was.wind));
		}
	}

	public Dimensions() {
		super(Rule.CODEC, FileToIdConverter.json("dragonfly/dimensions"));
	}

	@Override
	protected void apply(Map<Identifier, Rule> read, ResourceManager manager, ProfilerFiller profiler) {
		Map<Identifier, Climate> now = new HashMap<>();
		for (Map.Entry<Identifier, Rule> file : Named.inOrder(read)) {
			file.getValue().dimensions.forEach(id -> now.put(id, file.getValue().over(now.getOrDefault(id, USUAL))));
		}
		known = Map.copyOf(now);
	}

	public static Climate of(Level level) {
		return known.getOrDefault(level.dimension().identifier(), USUAL);
	}
}
