package dev.dragonfly.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.dragonfly.DragonFly;
import dev.dragonfly.block.BlockTraits;
import dev.dragonfly.block.Materials;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.net.MaterialsPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Что движок знает о блоках. */
public final class MaterialsTest {
	/** Свойства есть у каждого блока игры, и ни один не забыт. Таблица всех блоков ложится рядом: её удобно просмотреть глазами. */
	@GameTest
	public void every_block_has_its_material(GameTestHelper test) throws IOException {
		List<String> wrong = new ArrayList<>();
		try (PrintWriter table = new PrintWriter(Files.newBufferedWriter(Path.of("blocks.tsv")))) {
			table.println("блок\tмасса, кг\tтрение\tотскок\tлипкость, кПа\tпрочность, кДж");
			for (Block block : BuiltInRegistries.BLOCK) {
				BlockState state = block.defaultBlockState();
				Identifier id = BuiltInRegistries.BLOCK.getKey(block);
				if (state.isAir() || state.liquid() || !id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE)) {
					continue;
				}
				BlockTraits traits = BlockTraits.of(Block.getId(state));
				table.printf(Locale.ROOT, "%s\t%.1f\t%.3f\t%.2f\t%.0f\t%.3g%n", id.getPath(), traits.mass(), traits.friction(), traits.bounce(), traits.stick(), traits.strength());
				Materials.Made made = Materials.of(state, false);
				if (!made.named()) {
					wrong.add(id.getPath() + " не назван");
				}
				if (traits.mass() <= 0 && made.material().density() > 0 && !state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) {
					wrong.add(id.getPath() + " не весит ничего");
				}
			}
		}
		test.assertTrue(wrong.isEmpty(), "Свойства блоков: " + wrong);
		test.succeed();
	}

	/** Игроку материалы сервера доходят слово в слово, и пакет невелик. */
	@GameTest
	public void a_player_learns_the_same_materials(GameTestHelper test) {
		MaterialsPayload told = new MaterialsPayload(Materials.sheets());
		ByteBuf wire = Unpooled.buffer();
		MaterialsPayload.CODEC.encode(wire, told);
		int size = wire.readableBytes();
		test.assertTrue(told.sheets().size() > 90 && size < 1 << 17, "Материалов " + told.sheets().size() + ", байт " + size);
		test.assertTrue(MaterialsPayload.CODEC.decode(wire).equals(told), "Дошло не то, что послано");
		test.succeed();
	}

	/** В датапаке нет опечаток: каждое имя — настоящий блок, и назван он один раз. */
	@GameTest
	public void every_name_is_a_block(GameTestHelper test) throws IOException {
		Map<String, String> named = new HashMap<>();
		List<String> wrong = new ArrayList<>();
		Path folder = FabricLoader.getInstance().getModContainer(DragonFly.ID).orElseThrow().findPath("data/dragonfly/dragonfly/materials").orElseThrow();
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : files.toList()) {
				JsonObject sheet = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
				List<JsonElement> names = new ArrayList<>(sheet.getAsJsonArray("blocks").asList());
				if (sheet.has("hollow")) {
					sheet.getAsJsonArray("hollow").forEach(part -> names.addAll(part.getAsJsonObject().getAsJsonArray("blocks").asList()));
				}
				for (JsonElement element : names) {
					String name = element.getAsString(), before = named.put(name, file.getFileName().toString());
					if (before != null) {
						wrong.add(name + " и в " + before + ", и в " + file.getFileName());
					}
					if (!name.startsWith("#") && !BuiltInRegistries.BLOCK.containsKey(Identifier.parse(name))) {
						wrong.add(name + " из " + file.getFileName() + " не блок");
					}
				}
			}
		}
		test.assertTrue(wrong.isEmpty(), "Имена в датапаке: " + wrong);
		test.succeed();
	}

	/** Масса — плотность на объём, поэтому у ступенек и плит она выходит сама. */
	@GameTest
	public void weight_follows_the_shape(GameTestHelper test) {
		weighs(test, Blocks.STONE.defaultBlockState(), 2600);
		weighs(test, Blocks.STONE_SLAB.defaultBlockState(), 1300);
		weighs(test, Blocks.STONE_STAIRS.defaultBlockState(), 1950);
		weighs(test, Blocks.OAK_PLANKS.defaultBlockState(), 720);
		// столб забора 4×4 пикселя: он не выше блока, хотя перепрыгнуть его нельзя
		weighs(test, Blocks.OAK_FENCE.defaultBlockState(), 45);
		weighs(test, Blocks.IRON_BLOCK.defaultBlockState(), 7870);
		weighs(test, Blocks.GOLD_BLOCK.defaultBlockState(), 19300);
		test.succeed();
	}

	private static void weighs(GameTestHelper test, BlockState state, float mass) {
		float is = BlockTraits.of(Block.getId(state)).mass();
		test.assertTrue(Math.abs(is - mass) < mass * 0.001, state + " весит " + is + " вместо " + mass);
	}

	/** Чем блоки отличаются друг от друга на деле. */
	@GameTest
	public void blocks_have_character(GameTestHelper test) {
		BlockTraits ice = traits(Blocks.ICE), stone = traits(Blocks.STONE), slime = traits(Blocks.SLIME_BLOCK), honey = traits(Blocks.HONEY_BLOCK);
		test.assertTrue(ice.friction() < stone.friction() / 10, "Лёд скользит");
		test.assertTrue(slime.bounce() > 0.5 && stone.bounce() < 0.1, "Слизь пружинит, камень нет");
		test.assertTrue(honey.stick() > 0 && stone.stick() == 0, "Мёд липнет, камень нет");
		test.assertTrue(slime.stick() < 0 && traits(Blocks.RED_GLAZED_TERRACOTTA).stick() < 0, "К слизи и глазурованной терракоте не липнет ничего");
		test.assertTrue(traits(Blocks.GLASS).strength() < stone.strength() / 10, "Стекло бьётся раньше камня");
		test.assertTrue(traits(Blocks.OBSIDIAN).strength() > stone.strength() * 10, "Обсидиан крепче камня");
		test.assertTrue(traits(Blocks.BEDROCK).strength() == BlockTraits.UNBREAKABLE, "Бедрок не ломается");
		// чего нет в воде, то и плавает
		test.assertTrue(traits(Blocks.OAK_LOG).mass() < 1000 && traits(Blocks.ICE).mass() < 1000 && stone.mass() > 1000, "Дерево и лёд легче воды");
		test.succeed();
	}

	/** Мёд держит под собой и камень, и железо в восемь тонн. А глазурованной терракоте мёд нипочём, как и у поршня. */
	@GameTest(maxTicks = 100)
	public void honey_carries_iron_but_not_glazed_terracotta(GameTestHelper test) {
		ServerConstruct stone = hang(test, 1, Blocks.STONE), iron = hang(test, 3, Blocks.IRON_BLOCK), glazed = hang(test, 5, Blocks.LIME_GLAZED_TERRACOTTA);
		double from = test.absolutePos(new BlockPos(0, 4, 0)).getY();
		Shipyard.live(test, stone, t -> {
			if (t == 60) {
				Shipyard.near(test, "Камень висит на мёде", from, stone.bounds().minY, 0.07);
				Shipyard.near(test, "Железо висит на мёде", from, iron.bounds().minY, 0.07);
				Shipyard.check(test, glazed.bounds().maxY < from, "Терракота не прилипла, а она на высоте %.2f", glazed.bounds().minY - from);
				test.succeed();
			}
		});
	}

	private static ServerConstruct hang(GameTestHelper test, int x, Block block) {
		test.setBlock(new BlockPos(x, 5, 3), Blocks.HONEY_BLOCK);
		test.setBlock(new BlockPos(x, 4, 3), block);
		return Shipyard.assemble(test, x, 4, 3, x, 4, 3);
	}

	/** Конструкция с мёдом на боку висит на каменной стене. На стене из слизи и глазурованной терракоты — нет: к ним мёд не липнет и у самой игры. */
	@GameTest(maxTicks = 100)
	public void honey_clings_to_a_wall(GameTestHelper test) {
		Block[] walls = {Blocks.STONE, Blocks.SLIME_BLOCK, Blocks.LIME_GLAZED_TERRACOTTA};
		ServerConstruct[] hung = new ServerConstruct[walls.length];
		for (int i = 0; i < walls.length; i++) {
			int z = i * 3;
			Shipyard.fill(test, 0, 0, z, 0, 6, z, walls[i]);
			test.setBlock(new BlockPos(1, 5, z), Blocks.HONEY_BLOCK);
			test.setBlock(new BlockPos(2, 5, z), Blocks.STONE);
			hung[i] = Shipyard.assemble(test, 1, 5, z, 2, 5, z);
		}
		double from = test.absolutePos(new BlockPos(0, 5, 0)).getY();
		Shipyard.live(test, hung[0], t -> {
			if (t == 60) {
				Shipyard.near(test, "На камне висит", from, hung[0].bounds().minY, 0.07);
				for (int i = 1; i < walls.length; i++) {
					Shipyard.check(test, hung[i].bounds().minY < from - 3, "%s держит, высота %.2f", walls[i], hung[i].bounds().minY - from);
				}
				test.succeed();
			}
		});
	}

	/** Слизь подбрасывает упавшее почти на две трети высоты, камень — нет. */
	@GameTest(maxTicks = 100)
	public void slime_throws_back_and_stone_does_not(GameTestHelper test) {
		Shipyard.fill(test, 0, 0, 0, 3, 0, 7, Blocks.SLIME_BLOCK);
		Shipyard.fill(test, 4, 0, 0, 7, 0, 7, Blocks.STONE);
		ServerConstruct[] falling = new ServerConstruct[2];
		for (int i = 0; i < 2; i++) {
			BlockPos at = new BlockPos(1 + i * 4, 5, 3);
			test.setBlock(at, Blocks.OAK_LOG);
			falling[i] = Shipyard.assemble(test, at.getX(), at.getY(), at.getZ(), at.getX(), at.getY(), at.getZ());
		}
		double floor = test.absolutePos(BlockPos.ZERO).getY() + 1;
		double[] low = {9, 9}, top = {0, 0};
		Shipyard.live(test, falling[0], t -> {
			for (int i = 0; i < 2; i++) {
				double height = falling[i].bounds().minY - floor;
				low[i] = Math.min(low[i], height);
				// после первого удара
				if (low[i] < 0.5) {
					top[i] = Math.max(top[i], height);
				}
			}
			if (t == 45) {
				Shipyard.check(test, top[0] > 2 && top[0] < 2.9, "Со слизи подпрыгнуло на %.2f", top[0]);
				Shipyard.check(test, top[1] < 0.5, "С камня подпрыгнуло на %.2f", top[1]);
				test.succeed();
			}
		});
	}

	/** По льду конструкция едет дальше, чем по камню, во много раз. */
	@GameTest(maxTicks = 100)
	public void ice_is_slippery_for_ships_too(GameTestHelper test) {
		Shipyard.fill(test, 0, 0, 0, 7, 0, 3, Blocks.PACKED_ICE);
		Shipyard.fill(test, 0, 0, 4, 7, 0, 7, Blocks.STONE);
		ServerConstruct[] sleds = new ServerConstruct[2];
		for (int i = 0; i < 2; i++) {
			test.setBlock(new BlockPos(1, 1, 1 + i * 4), Blocks.OAK_PLANKS);
			sleds[i] = Shipyard.assemble(test, 1, 1, 1 + i * 4, 1, 1, 1 + i * 4);
		}
		double[] from = new double[2];
		Shipyard.live(test, sleds[0], t -> {
			for (int i = 0; i < 2; i++) {
				if (t == 5) {
					from[i] = sleds[i].bounds().minX;
					ServerConstructs.of(test.getLevel()).launch(sleds[i], new Vec3(3, 0, 0), Vec3.ZERO);
				}
			}
			if (t == 30) {
				double ice = sleds[0].bounds().minX - from[0], stone = sleds[1].bounds().minX - from[1];
				// v·t − μ·g·t²/2 и v²/2μg
				Shipyard.near(test, "Путь по льду", 3 * 1.25 - 0.035 * 9.81 * 1.25 * 1.25 / 2, ice, 0.2);
				Shipyard.near(test, "Путь по камню", 9 / (2 * 0.5 * 9.81), stone, 0.2);
				test.succeed();
			}
		});
	}

	private static BlockTraits traits(Block block) {
		return BlockTraits.of(Block.getId(block.defaultBlockState()));
	}

	/** Всё, что есть в моде, лежит и в его вкладке. */
	@GameTest
	public void everything_is_on_the_tab(GameTestHelper test) {
		CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(DragonFly.id("tab"));
		tab.buildContents(new CreativeModeTab.ItemDisplayParameters(test.getLevel().enabledFeatures(), true, test.getLevel().registryAccess()));
		List<Identifier> forgotten = BuiltInRegistries.ITEM.keySet().stream().filter(id -> id.getNamespace().equals(DragonFly.ID)
				&& !tab.contains(new ItemStack(BuiltInRegistries.ITEM.getValue(id)))).toList();
		Shipyard.check(test, forgotten.isEmpty(), "нет во вкладке: %s", forgotten);
		test.succeed();
	}
}
