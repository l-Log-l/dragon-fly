package dev.dragonfly.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.api.device.Surface;
import dev.dragonfly.api.device.Thrust;
import dev.dragonfly.api.device.Wing;
import dev.dragonfly.block.Named;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Устройства, описанные датапаком: сказанное файлом равно сказанному кодом, а опечатка названа по имени. */
class DeviceFilesTest {
	static {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private static final BlockState LAMP = Blocks.REDSTONE_LAMP.defaultBlockState(), LIT = LAMP.setValue(BlockStateProperties.LIT, true);

	private static List<DeviceFiles.Rule> read(String json) {
		return ExtraCodecs.compactListCodec(DeviceFiles.Rule.CODEC).parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow(IllegalStateException::new);
	}

	/** Файлы по именам: чем дальше имя, тем файл важнее. */
	private static Map<Block, Map<BlockState, List<@Nullable Fitting>>> all(Map<String, String> files) {
		Map<Identifier, List<DeviceFiles.Rule>> read = new HashMap<>();
		files.forEach((name, json) -> read.put(Identifier.parse(name), read(json)));
		return DeviceFiles.resolve(Named.inOrder(read));
	}

	private static List<@Nullable Fitting> say(String json, BlockState state) {
		return all(Map.of("test:file", json)).getOrDefault(state.getBlock(), Map.of()).getOrDefault(state, List.of());
	}

	private static void same(String json, BlockState state, @Nullable Device... wanted) {
		assertEquals(Arrays.asList(wanted), say(json, state), json);
	}

	/** Чего в описании не так: ошибка обязана сказать это словами. */
	private static void refused(String json, String... words) {
		String why = ExtraCodecs.compactListCodec(DeviceFiles.Rule.CODEC).parse(JsonOps.INSTANCE, JsonParser.parseString(json)).error().orElseThrow(() -> new AssertionError("прочитано: " + json)).message();
		for (String word : words) {
			assertTrue(why.contains(word), "нет слова «" + word + "»: " + why);
		}
	}

	@Test
	void a_file_says_what_code_would() {
		same("{ 'blocks': 'redstone_lamp', 'thrust': { 'along': 'up', 'newtons': 5 } }", LAMP, Thrust.along(Direction.UP).newtons(5));
		same("{ 'blocks': 'minecraft:redstone_lamp', 'thrust': { 'around': 'north', 'newtons': 5, 'fades': 90 } }", LAMP, Thrust.around(Direction.NORTH).newtons(5).fades(90));
		same("{ 'blocks': ['redstone_lamp'], 'lift': { 'kilograms': 50 } }", LAMP, Thrust.up().inAir().kilograms(50));
		same("{ 'blocks': ['redstone_lamp'], 'lift': { 'kilograms': 50, 'in': 'water', 'power': 0.5 } }", LAMP, Thrust.up().inWater().kilograms(50).power(0.5));
		same("{ 'blocks': 'redstone_lamp', 'wing': [{ 'across': 'up' }, { 'across': 'east', 'area': 3, 'aspect': 2, 'rudder': 10, 'at': [0, 1, 2] }] }", LAMP,
				Wing.across(Direction.UP), Wing.across(Direction.EAST).area(3).aspect(2).rudder(10).at(0, 1, 2));
		same("{ 'blocks': 'redstone_lamp', 'surface': { 'belt': 'east', 'speed': 3, 'friction': 1 } }", LAMP, Surface.belt(Direction.EAST, 3).friction(1));
		same("{ 'blocks': 'redstone_lamp', 'surface': { 'friction': 0.1 } }", LAMP, Surface.still().friction(0.1));
		same("{ 'blocks': 'redstone_lamp', 'ballast': { 'kilograms': 90, 'at': [1.5, 0.5, 1.5], 'size': [3, 1, 3] } }", LAMP, Ballast.kilograms(90).at(1.5, 0.5, 1.5).size(3, 1, 3));
		same("{ 'blocks': 'redstone_lamp', 'gyro': { 'newton_meters': 7, 'still': true } }", LAMP, Gyro.of(7).still());
		same("{ 'blocks': 'redstone_lamp', 'thrust': { 'along': 'up', 'newtons': 5, 'steered': true, 'at': [0.5, 1, 0.5], 'twist': -2 } }", LAMP,
				Thrust.along(Direction.UP).newtons(5).steered().at(0.5, 1, 0.5).twist(-2));
		same("{ 'blocks': 'redstone_lamp', 'thrust': { 'along': 'up', 'newtons': 5, 'steered': false } }", LAMP, Thrust.along(Direction.UP).newtons(5));
	}

	/** Сторона — имя или свойство блока, каким бы оно ни было: сторона, ось или «куда смотрит и где верх». */
	@Test
	void a_side_may_be_a_property() {
		String along = "{ 'blocks': '%s', 'thrust': { '%s': '%s', 'newtons': 5 } }";
		BlockState furnace = Blocks.FURNACE.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
		same(along.formatted("furnace", "along", "facing"), furnace, Thrust.along(Direction.WEST).newtons(5));
		same(along.formatted("furnace", "against", "facing"), furnace, Thrust.along(Direction.EAST).newtons(5));
		BlockState log = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
		same(along.formatted("oak_log", "around", "axis"), log, Thrust.around(Direction.SOUTH).newtons(5));
		BlockState crafter = Blocks.CRAFTER.defaultBlockState();
		same(along.formatted("crafter", "along", "orientation"), crafter, Thrust.along(crafter.getValue(BlockStateProperties.ORIENTATION).front()).newtons(5));
	}

	/** Номер устройства не зависит от состояния: по нему спрашивают силу. */
	@Test
	void numbers_do_not_move() {
		String two = "[{ 'blocks': 'redstone_lamp', 'when': { 'lit': %s }, 'thrust': { 'along': 'up', 'newtons': 1 } }, { 'blocks': 'redstone_lamp', 'gyro': { 'newton_meters': 2 } }]";
		for (String yes : List.of("true", "'true'", "['true']")) {
			same(two.formatted(yes), LAMP, null, Gyro.of(2));
			same(two.formatted(yes), LIT, Thrust.along(Direction.UP).newtons(1), Gyro.of(2));
		}
	}

	@Test
	void when_understands_numbers() {
		String json = "{ 'blocks': 'respawn_anchor', 'when': { 'charges': %s }, 'gyro': { 'newton_meters': 2 } }";
		Map<String, List<Integer>> cases = Map.of("3", List.of(3), "'3'", List.of(3), "[0, 4]", List.of(0, 4), "{ 'min': 2 }", List.of(2, 3, 4), "{ 'max': 1 }", List.of(0, 1), "{ 'min': 1, 'max': 2 }", List.of(1, 2));
		cases.forEach((when, fits) -> {
			for (int charges = 0; charges <= 4; charges++) {
				BlockState state = Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES, charges);
				assertEquals(fits.contains(charges), !say(json.formatted(when), state).isEmpty(), when + " и " + charges);
			}
		});
	}

	/** О блоке говорит последний файл, а в нём — всё, что о нём сказано. Порядок — по имени файла, чей бы он ни был, и только наш всегда первый. */
	@Test
	void the_last_file_is_right() {
		String gyro = "{ 'blocks': '%s', 'gyro': { 'newton_meters': %s } }";
		Map<Block, Map<BlockState, List<@Nullable Fitting>>> all = all(Map.of(
				"dragonfly:zzz", gyro.formatted("redstone_lamp", 1),
				"alpha:one", "[" + gyro.formatted("redstone_lamp", 2) + "," + gyro.formatted("redstone_lamp", 3) + "]",
				"beta:first", gyro.formatted("furnace", 4),
				"alpha:second", "{ 'blocks': 'furnace' }",
				"beta:third", gyro.formatted("some_mod:engine", 5)));
		assertEquals(List.of(Gyro.of(2), Gyro.of(3)), all.get(Blocks.REDSTONE_LAMP).get(LAMP), "свой файл важнее чужого");
		// назван без устройств — выключен, и это тоже ответ: код такого блока спрашивать уже не будут
		assertEquals(Map.of(), all.get(Blocks.FURNACE));
		assertEquals(2, all.size());
	}

	/** Опечатку мы называем и подсказываем, как бывает. */
	@Test
	void a_misprint_is_named() {
		refused("{ 'blocks': 'stone', 'trust': {} }", "trust", "thrust");
		refused("{ 'blocks': 'stone', 'thrust': { 'along': 'up', 'newtons': 5, 'fade': 3 } }", "fade", "fades");
		refused("{ 'blocks': 'stone', 'wing': { 'across': 'up', 'size': 3 } }", "size", "area");
		refused("{ 'blocks': 'stone', 'gyro': { 'newtons': 3 } }", "newtons", "newton_meters");
		refused("{ 'blocks': 'stone', 'thrust': { 'along': 'up' } }", "newtons", "kilograms", "curve");
		refused("{ 'blocks': 'stone', 'thrust': { 'along': 'up', 'newtons': 5, 'kilograms': 5 } }", "один раз");
		refused("{ 'blocks': 'stone', 'thrust': { 'newtons': 5 } }", "along", "against", "around");
		refused("{ 'blocks': 'stone', 'thrust': { 'along': 'up', 'against': 'up', 'newtons': 5 } }", "один раз");
		refused("{ 'blocks': 'stone', 'thrust': { 'along': 'up', 'newtons': 5, 'in': 'lava' } }", "lava", "water");
		refused("{ 'blocks': 'respawn_anchor', 'when': { 'charges': { 'least': 3 } } }", "least", "min");
		same("{ '_': 'заметка', 'blocks': 'redstone_lamp', 'gyro': { '_why': 'просто так', 'newton_meters': 3 } }", LAMP, Gyro.of(3));
	}

	/** Ошибка, которая видна только рядом с самим блоком, выключает его одного. */
	@Test
	void a_wrong_block_does_not_spoil_the_rest() {
		for (String wrong : List.of(
				"'when': { 'powered': true }, 'gyro': { 'newton_meters': 1 }",
				"'when': { 'lit': 'maybe' }, 'gyro': { 'newton_meters': 1 }",
				"'when': { 'lit': { 'min': 1 } }, 'gyro': { 'newton_meters': 1 }",
				"'thrust': { 'along': 'facing', 'newtons': 5 }",
				"'thrust': { 'along': 'lit', 'newtons': 5 }",
				"'thrust': { 'around': 'up', 'newtons': 5, 'twist': 1 }",
				"'thrust': { 'along': 'up', 'newtons': 5, 'power': 'level' }",
				"'thrust': { 'along': 'up', 'curve': [[0, 5], [5000, 1]] }",
				"'gyro': { 'newton_meters': -1 }")) {
			Map<Block, Map<BlockState, List<@Nullable Fitting>>> all = all(Map.of("test:file", "[{ 'blocks': 'redstone_lamp', " + wrong + " }, { 'blocks': 'furnace', 'gyro': { 'newton_meters': 1 } }]"));
			assertEquals(Map.of(), all.get(Blocks.REDSTONE_LAMP), wrong);
			assertEquals(List.of(Gyro.of(1)), all.get(Blocks.FURNACE).get(Blocks.FURNACE.defaultBlockState()), wrong);
		}
	}

	/** Доля от свойства: число — от наибольшего своего значения, а «да» — вся. */
	@Test
	void power_grows_with_a_property() {
		String json = "{ 'blocks': '%s', 'thrust': { 'along': 'up', 'newtons': 8, 'power': '%s' } }";
		same(json.formatted("redstone_lamp", "lit"), LIT, Thrust.along(Direction.UP).newtons(8).power(1));
		same(json.formatted("redstone_lamp", "lit"), LAMP, Thrust.along(Direction.UP).newtons(8).power(0));
		same(json.formatted("respawn_anchor", "charges"), Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(BlockStateProperties.RESPAWN_ANCHOR_CHARGES, 3), Thrust.along(Direction.UP).newtons(8).power(0.75));
		assertNull(all(Map.of("test:file", json.formatted("some_mod:engine", "on"))).get(Blocks.REDSTONE_LAMP));
	}
}
