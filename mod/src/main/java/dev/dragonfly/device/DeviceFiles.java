package dev.dragonfly.device;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.api.device.Surface;
import dev.dragonfly.api.device.Thrust;
import dev.dragonfly.api.device.Wing;
import dev.dragonfly.block.Named;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.Direction;
import net.minecraft.core.FrontAndTop;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Устройства без кода: {@code data/<мод>/dragonfly/devices/*.json}, в файле — одно описание или список. О блоке говорит последний файл, где он
 * назван, и всё, что в нём о нём сказано, складывается. Имя важнее тега. Назвали блок и ничего ему не дали — он ничего и не делает.
 *
 * <pre>{@code
 * { "blocks": "mymod:big_fan", "when": { "powered": true }, "thrust": { "along": "facing", "newtons": 40000, "fades": 30, "in": "air" } }
 * }</pre>
 */
public final class DeviceFiles extends SimpleJsonResourceReloadListener<List<DeviceFiles.Rule>> {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/data");
	private static List<Map.Entry<Identifier, List<Rule>>> files = List.of();

	/** Одно устройство из файла: каким оно будет у блока в этом состоянии. */
	private interface Part {
		Fitting of(BlockState state);
	}

	/**
	 * Что делают эти блоки.
	 *
	 * @param when в каком состоянии: свойство и подходящие значения
	 */
	public record Rule(List<String> blocks, Map<String, Match> when, List<Push> thrust, List<Lift> lift, List<Sail> wing, List<Spin> gyro, List<Weight> ballast, List<Run> surface) {
		static final Codec<Rule> CODEC = strict(RecordCodecBuilder.mapCodec(i -> i.group(
				ExtraCodecs.compactListCodec(Codec.STRING).fieldOf("blocks").forGetter(Rule::blocks),
				Codec.unboundedMap(Codec.STRING, Match.CODEC).optionalFieldOf("when", Map.of()).forGetter(Rule::when),
				ExtraCodecs.compactListCodec(Push.CODEC).optionalFieldOf("thrust", List.of()).forGetter(Rule::thrust),
				ExtraCodecs.compactListCodec(Lift.CODEC).optionalFieldOf("lift", List.of()).forGetter(Rule::lift),
				ExtraCodecs.compactListCodec(Sail.CODEC).optionalFieldOf("wing", List.of()).forGetter(Rule::wing),
				ExtraCodecs.compactListCodec(Spin.CODEC).optionalFieldOf("gyro", List.of()).forGetter(Rule::gyro),
				ExtraCodecs.compactListCodec(Weight.CODEC).optionalFieldOf("ballast", List.of()).forGetter(Rule::ballast),
				ExtraCodecs.compactListCodec(Run.CODEC).optionalFieldOf("surface", List.of()).forGetter(Rule::surface)
		).apply(i, Rule::new)));

		/** Что они делают в этом состоянии. В неподходящем — столько же пустых мест, чтобы номера остальных не менялись. */
		private List<@Nullable Fitting> fittings(BlockState state) {
			boolean now = true;
			for (Map.Entry<String, Match> one : when.entrySet()) {
				now &= one.getValue().fits(state, property(state, one.getKey()));
			}
			List<@Nullable Fitting> all = new ArrayList<>();
			for (Part part : Stream.of(thrust, lift, wing, gyro, ballast, surface).<Part>flatMap(List::stream).toList()) {
				// и там, где оно молчит: ошибку в описании лучше показать сразу
				Fitting fitting = part.of(state);
				all.add(now ? fitting : null);
			}
			return all;
		}
	}

	/** Какое значение подходит: названное, любое из списка или число между двумя. */
	record Match(List<String> any, Optional<Integer> min, Optional<Integer> max) {
		/** Пишут кто как привык: {@code "true"}, {@code true}, {@code 7}. */
		private static final Codec<String> VALUE = Codec.either(Codec.STRING, Codec.either(Codec.BOOL, Codec.INT)).xmap(
				said -> said.map(text -> text, other -> other.map(String::valueOf, String::valueOf)), Either::left);
		private static final Codec<Match> SPAN = strict(RecordCodecBuilder.<Match>mapCodec(i -> i.group(
				Codec.INT.optionalFieldOf("min").forGetter(Match::min),
				Codec.INT.optionalFieldOf("max").forGetter(Match::max)
		).apply(i, (min, max) -> new Match(List.of(), min, max)))).validate(match -> once(match.min, match.max) > 0 ? DataResult.success(match) : DataResult.error(() -> "Нужно min, max или оба"));
		static final Codec<Match> CODEC = Codec.either(ExtraCodecs.compactListCodec(VALUE), SPAN).xmap(
				said -> said.map(any -> new Match(any, Optional.empty(), Optional.empty()), span -> span), match -> match.any.isEmpty() ? Either.right(match) : Either.left(match.any));

		private <T extends Comparable<T>> boolean fits(BlockState state, Property<T> property) {
			T now = state.getValue(property);
			if (!any.isEmpty()) {
				boolean fits = false;
				for (String name : any) {
					fits |= now.equals(property.getValue(name).orElseThrow(() -> new IllegalArgumentException("у «" + property.getName() + "» нет значения «" + name + "»")));
				}
				return fits;
			}
			if (now instanceof Integer number) {
				return number >= min.orElse(number) && number <= max.orElse(number);
			}
			throw new IllegalArgumentException("min и max — для чисел, а «" + property.getName() + "» не число");
		}
	}

	/**
	 * Сила и всё, от чего она зависит.
	 *
	 * @param power её доля: число или имя свойства, вместе с которым она растёт
	 */
	private record Force(Optional<Double> newtons, Optional<Double> kilograms, Optional<List<List<Double>>> curve, Optional<Double> fades, Optional<Thruster.In> in,
			Optional<Either<Double, String>> power, Optional<Either<Boolean, List<Double>>> steered, Optional<Vec3> at) {
		private static final Codec<Thruster.In> IN = Codec.STRING.comapFlatMap(name -> switch (name) {
			case "air" -> DataResult.success(Thruster.In.AIR);
			case "water" -> DataResult.success(Thruster.In.WATER);
			default -> DataResult.error(() -> "Держатся за air или за water, а не за «" + name + "»");
		}, in -> in.name().toLowerCase(Locale.ROOT));

		static final MapCodec<Force> CODEC = RecordCodecBuilder.<Force>mapCodec(i -> i.group(
				Codec.DOUBLE.optionalFieldOf("newtons").forGetter(Force::newtons),
				Codec.DOUBLE.optionalFieldOf("kilograms").forGetter(Force::kilograms),
				Codec.DOUBLE.listOf(2, 2).listOf(1, Integer.MAX_VALUE).optionalFieldOf("curve").forGetter(Force::curve),
				Codec.DOUBLE.optionalFieldOf("fades").forGetter(Force::fades),
				IN.optionalFieldOf("in").forGetter(Force::in),
				Codec.either(Codec.DOUBLE, Codec.STRING).optionalFieldOf("power").forGetter(Force::power),
				Codec.either(Codec.BOOL, Codec.DOUBLE.listOf(2, 2)).optionalFieldOf("steered").forGetter(Force::steered),
				Vec3.CODEC.optionalFieldOf("at").forGetter(Force::at)
		).apply(i, Force::new)).validate(force -> once(force.newtons, force.kilograms, force.curve) == 1 ? DataResult.success(force)
				: DataResult.error(() -> "Силу называют один раз: newtons, kilograms или curve"));

		private Fitting of(Thrust thrust, BlockState state) {
			thrust = with(thrust, newtons, Thrust::newtons);
			thrust = with(thrust, kilograms, Thrust::kilograms);
			for (List<Double> point : curve.orElse(List.of())) {
				thrust = thrust.newtons(point.get(0), point.get(1));
			}
			thrust = with(thrust, fades, Thrust::fades);
			thrust = with(thrust, in, (one, where) -> where == Thruster.In.AIR ? one.inAir() : one.inWater());
			thrust = with(thrust, power, (one, share) -> one.power(share.map(number -> number, name -> share(state, property(state, name)))));
			thrust = with(thrust, steered, (one, how) -> how.map(yes -> yes ? one.steered() : one, span -> one.steered(span.get(0), span.get(1))));
			return (Fitting) with(thrust, at, (one, place) -> one.at(place.x, place.y, place.z));
		}
	}

	/** Тяга. {@code against} — против этой стороны: струя бьёт туда, а корабль летит обратно. */
	record Push(Optional<String> along, Optional<String> against, Optional<String> around, Optional<Double> twist, Force force) implements Part {
		static final Codec<Push> CODEC = strict(RecordCodecBuilder.<Push>mapCodec(i -> i.group(
				Codec.STRING.optionalFieldOf("along").forGetter(Push::along),
				Codec.STRING.optionalFieldOf("against").forGetter(Push::against),
				Codec.STRING.optionalFieldOf("around").forGetter(Push::around),
				Codec.DOUBLE.optionalFieldOf("twist").forGetter(Push::twist),
				Force.CODEC.forGetter(Push::force)
		).apply(i, Push::new)).validate(push -> once(push.along, push.against, push.around) == 1 ? DataResult.success(push)
				: DataResult.error(() -> "Сторону называют один раз: along, against или around")));

		@Override
		public Fitting of(BlockState state) {
			Thrust thrust = along.map(name -> Thrust.along(side(state, name)))
					.or(() -> against.map(name -> Thrust.along(side(state, name).getOpposite())))
					.orElseGet(() -> Thrust.around(side(state, around.orElseThrow())));
			return force.of(with(thrust, twist, Thrust::twist), state);
		}
	}

	/** То же, но к небу, как бы корабль ни накренился: шар. Держится он за воздух, пока не сказано иное. */
	record Lift(Force force) implements Part {
		static final Codec<Lift> CODEC = strict(Force.CODEC.xmap(Lift::new, Lift::force));

		@Override
		public Fitting of(BlockState state) {
			return force.of(Thrust.up().inAir(), state);
		}
	}

	record Sail(String across, Optional<Double> area, Optional<Double> aspect, Optional<Double> rudder, Optional<Vec3> at) implements Part {
		static final Codec<Sail> CODEC = strict(RecordCodecBuilder.mapCodec(i -> i.group(
				Codec.STRING.fieldOf("across").forGetter(Sail::across),
				Codec.DOUBLE.optionalFieldOf("area").forGetter(Sail::area),
				Codec.DOUBLE.optionalFieldOf("aspect").forGetter(Sail::aspect),
				Codec.DOUBLE.optionalFieldOf("rudder").forGetter(Sail::rudder),
				Vec3.CODEC.optionalFieldOf("at").forGetter(Sail::at)
		).apply(i, Sail::new)));

		@Override
		public Fitting of(BlockState state) {
			Wing wing = with(with(with(Wing.across(side(state, across)), area, Wing::area), aspect, Wing::aspect), rudder, Wing::rudder);
			return (Fitting) with(wing, at, (one, place) -> one.at(place.x, place.y, place.z));
		}
	}

	record Spin(double most, boolean level, boolean still) implements Part {
		static final Codec<Spin> CODEC = strict(RecordCodecBuilder.mapCodec(i -> i.group(
				Codec.DOUBLE.fieldOf("newton_meters").forGetter(Spin::most),
				Codec.BOOL.optionalFieldOf("level", false).forGetter(Spin::level),
				Codec.BOOL.optionalFieldOf("still", false).forGetter(Spin::still)
		).apply(i, Spin::new)));

		@Override
		public Fitting of(BlockState state) {
			Gyro gyro = Gyro.of(most);
			gyro = level ? gyro.level() : gyro;
			return (Fitting) (still ? gyro.still() : gyro);
		}
	}

	record Weight(double kilograms, Optional<Vec3> at, Optional<Vec3> size) implements Part {
		static final Codec<Weight> CODEC = strict(RecordCodecBuilder.mapCodec(i -> i.group(
				Codec.DOUBLE.fieldOf("kilograms").forGetter(Weight::kilograms),
				Vec3.CODEC.optionalFieldOf("at").forGetter(Weight::at),
				Vec3.CODEC.optionalFieldOf("size").forGetter(Weight::size)
		).apply(i, Weight::new)));

		@Override
		public Fitting of(BlockState state) {
			Ballast ballast = with(Ballast.kilograms(kilograms), at, (one, place) -> one.at(place.x, place.y, place.z));
			return (Fitting) with(ballast, size, (one, sides) -> one.size(sides.x, sides.y, sides.z));
		}
	}

	/** Бегущая поверхность. Ни {@code belt}, ни {@code around} — стоит, и названо одно трение. */
	record Run(Optional<String> belt, Optional<String> around, double speed, Optional<Double> friction) implements Part {
		static final Codec<Run> CODEC = strict(RecordCodecBuilder.<Run>mapCodec(i -> i.group(
				Codec.STRING.optionalFieldOf("belt").forGetter(Run::belt),
				Codec.STRING.optionalFieldOf("around").forGetter(Run::around),
				Codec.DOUBLE.optionalFieldOf("speed", 0.0).forGetter(Run::speed),
				Codec.DOUBLE.optionalFieldOf("friction").forGetter(Run::friction)
		).apply(i, Run::new)).validate(run -> once(run.belt, run.around) == (run.speed == 0 ? 0 : 1) ? DataResult.success(run)
				: DataResult.error(() -> "Лента — это belt или around и speed; без них у surface бывает только friction")));

		@Override
		public Fitting of(BlockState state) {
			Surface surface = belt.map(name -> Surface.belt(side(state, name), speed)).or(() -> around.map(name -> Surface.around(side(state, name), speed))).orElseGet(Surface::still);
			return (Fitting) with(surface, friction, Surface::friction);
		}
	}

	public DeviceFiles() {
		super(ExtraCodecs.compactListCodec(Rule.CODEC), FileToIdConverter.json("dragonfly/devices"));
	}

	@Override
	protected void apply(Map<Identifier, List<Rule>> read, ResourceManager manager, ProfilerFiller profiler) {
		files = Named.inOrder(read);
	}

	/** Раскладывает описания по состояниям блоков. Звать, когда теги уже на месте. */
	public static void resolve() {
		DeviceBook.write(resolve(files));
	}

	static Map<Block, Map<BlockState, List<@Nullable Fitting>>> resolve(List<Map.Entry<Identifier, List<Rule>>> files) {
		Map<Block, Map<BlockState, List<@Nullable Fitting>>> all = new Reference2ObjectOpenHashMap<>();
		for (boolean tags : new boolean[] {true, false}) {
			for (Map.Entry<Identifier, List<Rule>> file : files) {
				Map<Block, Set<Rule>> said = new Reference2ObjectOpenHashMap<>();
				for (Rule rule : file.getValue()) {
					rule.blocks.stream().filter(name -> Named.tag(name) == tags)
							.forEach(name -> Named.each(name, block -> said.computeIfAbsent(block, any -> new LinkedHashSet<>()).add(rule)));
				}
				said.forEach((block, rules) -> all.put(block, states(file.getKey(), block, rules)));
			}
		}
		return all;
	}

	/** Что этот блок делает в каждом своём состоянии. Ошибка в описании — и он не делает ничего, а остальные блоки работают. */
	private static Map<BlockState, List<@Nullable Fitting>> states(Identifier file, Block block, Set<Rule> rules) {
		Map<BlockState, List<@Nullable Fitting>> all = new Reference2ObjectOpenHashMap<>();
		try {
			for (BlockState state : block.getStateDefinition().getPossibleStates()) {
				List<@Nullable Fitting> fittings = new ArrayList<>();
				rules.forEach(rule -> fittings.addAll(rule.fittings(state)));
				if (!fittings.stream().allMatch(one -> one == null)) {
					all.put(state, Collections.unmodifiableList(fittings));
				}
			}
			return all;
		} catch (IllegalArgumentException | IllegalStateException wrong) {
			LOG.error("Устройства из файла {}, блок {}: {}", file, BuiltInRegistries.BLOCK.getKey(block), wrong.getMessage());
			return Map.of();
		}
	}

	// как читать

	/** Незнакомые поля игра пропускает молча, и опечатку в имени пришлось бы искать самому. Поле с подчёркиванием впереди — заметка для себя. */
	private static <T> Codec<T> strict(MapCodec<T> codec) {
		return new MapCodec<T>() {
			@Override
			public <A> Stream<A> keys(DynamicOps<A> ops) {
				return codec.keys(ops);
			}

			@Override
			public <A> DataResult<T> decode(DynamicOps<A> ops, MapLike<A> from) {
				Set<String> known = names(ops, codec.keys(ops)), strange = names(ops, from.entries().map(field -> field.getFirst()));
				strange.removeIf(name -> known.contains(name) || name.startsWith("_"));
				return strange.isEmpty() ? codec.decode(ops, from) : DataResult.error(() -> "Незнакомые поля " + strange + ", а бывают " + known);
			}

			private static <A> Set<String> names(DynamicOps<A> ops, Stream<A> keys) {
				return keys.map(key -> ops.getStringValue(key).result().orElse("?")).collect(Collectors.toCollection(TreeSet::new));
			}

			@Override
			public <A> RecordBuilder<A> encode(T value, DynamicOps<A> ops, RecordBuilder<A> to) {
				return codec.encode(value, ops, to);
			}
		}.codec();
	}

	/** Сколько из них названо. */
	private static long once(Optional<?>... said) {
		return Stream.of(said).filter(Optional::isPresent).count();
	}

	private static <D, T> D with(D device, Optional<T> said, BiFunction<D, T, D> change) {
		return said.map(value -> change.apply(device, value)).orElse(device);
	}

	private static Property<?> property(BlockState state, String name) {
		Property<?> property = state.getBlock().getStateDefinition().getProperty(name);
		if (property == null) {
			throw new IllegalArgumentException("нет свойства «" + name + "», а есть " + new TreeSet<>(state.getProperties().stream().map(Property::getName).toList()));
		}
		return property;
	}

	/** Сторона, названная прямо или свойством блока. */
	private static Direction side(BlockState state, String name) {
		Direction named = Direction.byName(name);
		return named != null ? named : switch (state.getValue(property(state, name))) {
			case Direction side -> side;
			case Direction.Axis axis -> axis.getPositive();
			case FrontAndTop both -> both.front();
			default -> throw new IllegalArgumentException("«" + name + "» — не сторона");
		};
	}

	/** Какая это доля от наибольшего. */
	private static double share(BlockState state, Property<?> property) {
		return switch (state.getValue(property)) {
			case Boolean on -> on ? 1 : 0;
			case Integer now -> (double) now / Collections.max(((IntegerProperty) property).getPossibleValues());
			default -> throw new IllegalArgumentException("«" + property.getName() + "» — не число");
		};
	}
}
