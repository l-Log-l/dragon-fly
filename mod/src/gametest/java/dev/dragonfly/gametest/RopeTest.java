package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.assemble;
import static dev.dragonfly.gametest.Shipyard.check;
import static dev.dragonfly.gametest.Shipyard.fill;
import static dev.dragonfly.gametest.Shipyard.guest;
import static dev.dragonfly.gametest.Shipyard.leave;
import static dev.dragonfly.gametest.Shipyard.live;
import static dev.dragonfly.gametest.Shipyard.look;
import static dev.dragonfly.gametest.Shipyard.near;
import static dev.dragonfly.gametest.Shipyard.only;
import static dev.dragonfly.gametest.Shipyard.play;
import static dev.dragonfly.gametest.Shipyard.put;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.construct.Rigging;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.ServerRope;
import dev.dragonfly.content.Contents;
import dev.dragonfly.net.RopeTouchPayload;
import dev.dragonfly.net.RopeTouchPayload.Act;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** Верёвка глазами мода и игрока: держит, огибает, рвётся, переезжает вместе с блоками — и моток никуда не девается. */
public class RopeTest {
	private static final double FALL = 9.81;
	/** Узел на грани отстоит от неё на столько, а середина верёвки идёт в стольких блоках от ребра. */
	private static final double OFF = 5 / 64.0, THICK = 1 / 16.0;
	private static final Block POST = Blocks.NETHER_BRICK_FENCE;
	/** О чьей пропаже моды услышали и отчего она. */
	private static final Map<UUID, List<Loss>> LOST = new HashMap<>();

	static {
		Rope.GONE.register((rope, why) -> LOST.computeIfAbsent(rope.uuid(), id -> new ArrayList<>()).add(why));
	}

	private static BlockPos at(GameTestHelper test, int x, int y, int z) {
		return test.absolutePos(new BlockPos(x, y, z));
	}

	private static Vec3 place(GameTestHelper test, double x, double y, double z) {
		return test.absoluteVec(new Vec3(x, y, z));
	}

	private static void lost(GameTestHelper test, Rope rope, Loss... why) {
		check(test, List.of(why).equals(LOST.getOrDefault(rope.uuid(), List.of())), "о пропаже сказано %s, а не %s", LOST.get(rope.uuid()), List.of(why));
	}

	/** Мотки, которые здесь лежат. */
	private static List<ItemEntity> coils(GameTestHelper test) {
		return test.getLevel().getEntitiesOfClass(ItemEntity.class, Shipyard.column(test), one -> one.getItem().is(Contents.ROPE));
	}

	private static Rigging rigging(GameTestHelper test) {
		return ServerConstructs.of(test.getLevel()).rigging();
	}

	private interface Risky {
		Construct run() throws AssemblyException;
	}

	private static ServerConstruct must(GameTestHelper test, Risky what) {
		try {
			return Shipyard.adopt(test, (ServerConstruct) what.run());
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
	}

	/** Идёт ли верёвка именно так: концы и все изгибы, от угла клетки. Ребро, которого она едва касается, не изгиб. */
	private static void runs(GameTestHelper test, String what, Rope rope, double error, Vec3... path) {
		List<Vec3> now = new ArrayList<>(rope.path()), want = Stream.of(path).map(test::absoluteVec).toList();
		for (int i = now.size() - 2; i > 0; i--) {
			if (now.get(i - 1).distanceTo(now.get(i)) + now.get(i).distanceTo(now.get(i + 1)) - now.get(i - 1).distanceTo(now.get(i + 1)) < 1e-3) {
				now.remove(i);
			}
		}
		boolean same = now.size() == want.size();
		for (int i = 0; same && i < want.size(); i++) {
			same = now.get(i).distanceTo(want.get(i)) <= error;
		}
		Vec3 zero = test.absoluteVec(Vec3.ZERO);
		check(test, same, "%s: верёвка идёт %s, а не %s", what, now.stream().map(one -> one.subtract(zero)).toList(), List.of(path));
	}

	// как держит

	/** Груз висит на всей длине, и натянута она ровно его весом. Блок, к которому привязана, исчез — груз падает, а моток остаётся там, где висел. */
	@GameTest(maxTicks = 120, skyAccess = true)
	public void a_load_hangs_until_its_block_is_gone(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		test.setBlock(3, 6, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 4, 3, Blocks.STONE_BRICKS);
		BlockPos boom = at(test, 3, 6, 3);
		ServerConstruct load = assemble(test, 3, 4, 3, 3, 4, 3);
		BlockPos crate = only(load);
		double weight = load.body().mass() * FALL;
		Rope rope = Rope.tie(Hook.block(boom, Direction.DOWN), Hook.block(crate, Direction.UP)).length(1.2).strength(weight * 20).drops(new ItemStack(Contents.ROPE)).add(level);
		check(test, rope.exists() && Rope.at(level, boom).equals(List.of(rope)) && Rope.at(level, crate).equals(List.of(rope)) && Rope.get(level, rope.uuid()) == rope, "верёвки не найти");
		live(test, load, t -> {
			if (t == 80) {
				check(test, rope.works() && Rope.of(load).equals(List.of(rope)) && load.connected().equals(List.of(load)), "не работает: %s", rope);
				near(test, "натяжение", weight, rope.tension(), weight * 0.01);
				// рвётся она, вытянувшись на десятую, а под двадцатой долей прочности вытянута на двухсотую
				near(test, "вытянулась", 1.2 * (1 + 0.1 / 20), rope.span(), 1e-3);
				near(test, "висит", 6 - OFF - rope.span() - OFF - 0.5, load.toWorld(crate).y - place(test, 0, 0, 0).y, 2e-3);
				check(test, load.asleep(), "висит, а не спит");
				lost(test, rope);
				level.removeBlock(boom, false);
			} else if (t == 83) {
				check(test, !rope.exists() && !rope.works() && rope.tension() == 0 && Rope.get(level, rope.uuid()) == null && Rope.of(load).isEmpty(), "привязана к пустоте: %s", rope);
				lost(test, rope, Loss.UNHOOKED);
				check(test, load.velocity().y < -0.5, "груз не падает: %s", load.velocity());
				List<ItemEntity> coils = coils(test);
				check(test, coils.size() == 1 && coils.getFirst().position().distanceTo(place(test, 3.5, 5.9, 3.5)) < 1, "мотков %d", coils.size());
				test.succeed();
			}
		});
	}

	/** Слабая рвётся, и моток остаётся у того конца, что в мире: за упавшим грузом его не догнать. */
	@GameTest(maxTicks = 40, skyAccess = true)
	public void a_weak_rope_snaps(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		test.setBlock(3, 6, 3, Blocks.STONE_BRICKS);
		test.setBlock(3, 4, 3, Blocks.IRON_BLOCK);
		ServerConstruct load = assemble(test, 3, 4, 3, 3, 4, 3);
		Rope rope = Rope.tie(Hook.block(only(load), Direction.UP), Hook.block(at(test, 3, 6, 3), Direction.DOWN)).strength(load.body().mass() * FALL * 0.5)
				.drops(new ItemStack(Contents.ROPE)).add(level);
		live(test, load, t -> {
			if (t == 12) {
				check(test, !rope.exists(), "выдержала вдвое больше, чем могла: %.0f Н", rope.tension());
				lost(test, rope, Loss.BROKEN);
				check(test, coils(test).size() == 1, "мотков %d", coils(test).size());
				check(test, load.connected().equals(List.of(load)) && load.velocity().y < -2, "груз не падает: %s", load.velocity());
				test.succeed();
			}
		});
	}

	/** Блока нет — нет и верёвки, и это не ошибка мода. */
	@GameTest(maxTicks = 20)
	public void nothing_to_hold_nothing_to_tie(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		test.setBlock(3, 3, 3, Blocks.OAK_PLANKS);
		Rope rope = Rope.tie(Hook.block(at(test, 3, 3, 3)), Hook.block(at(test, 5, 3, 3))).drops(new ItemStack(Contents.ROPE)).add(level);
		check(test, !rope.exists() && !rope.works() && rope.tension() == 0 && Rope.at(level, at(test, 3, 3, 3)).isEmpty(), "привязана к воздуху: %s", rope);
		rope.length(3);
		rope.reel(1, 1);
		rope.cut(place(test, 4, 3, 3));
		rope.remove();
		lost(test, rope);
		check(test, coils(test).isEmpty(), "из ничего выпал моток");
		test.succeed();
	}

	// через балку

	/** Груз висит за балкой, а верёвка перекинута через неё от столба по другую сторону. */
	private record Crane(ServerConstruct load, Rope rope, double weight) {
		static final double ROPE = 4.5;

		static Crane of(GameTestHelper test) {
			test.setBlock(1, 4, 3, POST);
			test.setBlock(5, 6, 3, Blocks.STONE_BRICKS);
			ServerConstruct load = assemble(test, 5, 6, 3, 5, 6, 3);
			// прямая от столба к грузу проходит чуть выше балки: сквозь что верёвка прошла, то её бы не держало
			Rope rope = Rope.tie(Hook.at(at(test, 1, 4, 3), Vec3.atLowerCornerOf(at(test, 1, 4, 3)).add(0.5, 0.3, 0.5)), Hook.block(only(load), Direction.WEST)).length(ROPE)
					.drops(new ItemStack(Contents.ROPE)).add(test.getLevel());
			return new Crane(load, rope, load.body().mass() * FALL);
		}

		/** Гасит раскачку, и на верёвке, и вокруг узла: сам маятник качался бы ещё долго. */
		void calm() {
			load.body().applyForce(load.velocity().scale(-4 * load.body().mass()));
			load.body().applyTorque(load.body().spin().scale(-Math.toRadians(2) * load.body().mass()));
		}

		void hangs(GameTestHelper test, String what, double error) {
			double over = Math.hypot(3 - THICK - 1.5, 5 + THICK - 4.3) + 1 + 2 * THICK, knot = 5 + THICK - (ROPE - over);
			runs(test, what, rope, error, new Vec3(1.5, 4.3, 3.5), new Vec3(3 - THICK, 5 + THICK, 3.5), new Vec3(4 + THICK, 5 + THICK, 3.5), new Vec3(4 + THICK, knot, 3.5));
			near(test, what + ": натяжение", weight, rope.tension(), weight * 0.01);
		}
	}

	/** Верёвка огибает оба ребра балки, а полежав на диске, лежит на них так же: груз не сдвинулся. */
	@GameTest(maxTicks = 400, skyAccess = true)
	public void a_rope_over_a_beam_remembers_how_it_lay(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		fill(test, 3, 4, 2, 3, 4, 4, Blocks.STONE_BRICKS);
		Crane crane = Crane.of(test);
		int[] back = {0};
		live(test, crane.load, t -> {
			if (t < 120) {
				crane.calm();
			} else if (t == 140) {
				crane.hangs(test, "висит", 0.02);
				ServerConstructs.of(level).rest(crane.load);
				check(test, crane.rope.exists() && !crane.rope.works() && crane.rope.path().size() == 4, "на диске: %s, изгибы %s", crane.rope, crane.rope.path());
			} else if (t > 150) {
				Construct load = ServerConstructs.of(level).summon(crane.load.uuid(), true);
				if (load != null && crane.rope.works() && back[0]++ == 30) {
					crane.hangs(test, "после диска", 0.02);
					lost(test, crane.rope);
					test.succeed();
				}
			}
		});
	}

	/** Груз только спущен и ещё падает, а верёвка от него до столба уже натянута над балкой: на ней он и повиснет. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_falling_load_catches_on_the_beam(GameTestHelper test) throws AssemblyException {
		ServerLevel level = test.getLevel();
		fill(test, 3, 4, 4, 5, 4, 4, Blocks.STONE_BRICKS);
		test.setBlock(4, 1, 7, POST);
		test.setBlock(4, 7, 3, Blocks.OAK_PLANKS);
		ServerConstruct load = (ServerConstruct) Construct.launch(level, at(test, 4, 7, 3));
		Rope rope = Rope.tie(Hook.block(at(test, 4, 1, 7)), Hook.block(only(load), Direction.UP)).length(7.8).add(level);
		live(test, load, t -> {
			if (t == 80) {
				check(test, rope.path().size() == 4, "верёвка идёт не через балку: %s", rope.path());
				lost(test, rope);
				test.succeed();
			}
		});
	}

	/** И новому движку, который о верёвках не слышал, их рассказывают вместе с изгибами. */
	@GameTest(maxTicks = 240, skyAccess = true, environment = "dragonfly-test:anew")
	public void a_new_engine_learns_the_ropes(GameTestHelper test) {
		fill(test, 3, 4, 2, 3, 4, 4, Blocks.STONE_BRICKS);
		Crane crane = Crane.of(test);
		live(test, crane.load, t -> {
			if (t < 120) {
				crane.calm();
			} else if (t == 140) {
				crane.hangs(test, "до", 0.02);
				Shipyard.anew(test.getLevel());
			} else if (t > 141) {
				check(test, crane.rope.works(), "новый движок о ней не знает");
				crane.hangs(test, "после", 0.03);
				if (t == 170) {
					lost(test, crane.rope);
					test.succeed();
				}
			}
		});
	}

	/** Балка — на корабле, повёрнутом на четверть. Он сел, его собрали опять — а изгибы всё на тех же рёбрах. Балки не стало — их тоже нет. */
	@GameTest(maxTicks = 500, skyAccess = true)
	public void bends_follow_their_blocks(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Blueprint plank = new Blueprint();
		for (int x = 0; x < 3; x++) {
			plank.set(new BlockPos(x, 0, 0), Blocks.OAK_PLANKS.defaultBlockState());
		}
		ServerConstruct beam = must(test, () -> Construct.build(level, plank, place(test, 3.5, 4.5, 3.5), new Quaterniond().rotateY(Math.PI / 2)));
		beam.body().setPinned(true);
		Crane crane = Crane.of(test);
		ServerConstruct[] again = {null};
		int[] landed = {0};
		live(test, crane.load, t -> {
			if (t < 120) {
				crane.calm();
			} else if (t == 140) {
				crane.hangs(test, "на корабле", 0.02);
				check(test, Rope.of(beam).isEmpty() && beam.connected().contains(crane.load), "к балке привязано %s, а соединена она с %s", Rope.of(beam), beam.connected());
				must(test, () -> {
					beam.land();
					return beam;
				});
			} else if (t > 140 && !beam.exists() && landed[0]++ < 80) {
				if (landed[0] == 1) {
					check(test, test.getBlockState(new BlockPos(3, 4, 3)).is(Blocks.OAK_PLANKS), "сел не туда");
				} else if (landed[0] == 20) {
					crane.hangs(test, "села", 0.03);
					again[0] = Shipyard.launch(test, 3, 4, 3);
					again[0].body().setPinned(true);
				} else if (landed[0] == 40) {
					crane.hangs(test, "собрана снова", 0.03);
					check(test, again[0].connected().contains(crane.load), "соединена с %s", again[0].connected());
					Shipyard.scrap(again[0]);
				} else if (landed[0] == 45) {
					check(test, crane.rope.exists() && crane.rope.works() && crane.rope.path().size() == 2, "балки нет, а верёвка идёт %s", crane.rope.path());
					lost(test, crane.rope);
					test.succeed();
				}
			}
		});
	}

	// блоки под узлами

	/** Блок сменил форму — узел остаётся на его грани: на плиту положили вторую, люк открыли. */
	@GameTest(maxTicks = 40)
	public void a_knot_stays_on_the_face_of_its_block(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockPos slab = at(test, 2, 2, 3), hatch = at(test, 5, 2, 3);
		level.setBlockAndUpdate(slab, Blocks.STONE_SLAB.defaultBlockState());
		level.setBlockAndUpdate(hatch, Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.WEST));
		Rope rope = Rope.tie(Hook.at(slab, Vec3.atLowerCornerOf(slab).add(0.5, 0.5, 0.5)), Hook.at(hatch, Vec3.atLowerCornerOf(hatch).add(0.5, 3 / 16.0, 0.5))).length(6).add(level);
		play(test, t -> {
			if (t == 4) {
				check(test, rope.works(), "между двумя местами мира не работает");
				runs(test, "сначала", rope, 1e-3, new Vec3(2.5, 2.5 + OFF, 3.5), new Vec3(3 + THICK, 2.5 + THICK, 3.5), new Vec3(5.5, 2 + 3 / 16.0 + OFF, 3.5));
				level.setBlockAndUpdate(slab, Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE));
				level.setBlockAndUpdate(hatch, level.getBlockState(hatch).setValue(TrapDoorBlock.OPEN, true));
			} else if (t == 7) {
				check(test, rope.exists() && rope.works(), "узел развязался");
				near(test, "на двойной плите", 3 + OFF - 2, rope.a().at().y - slab.getY(), 1e-6);
				// створка встала к восточной стене клетки: узел на той её грани, что ближе
				near(test, "на открытом люке", 1 - 3 / 16.0 - OFF, rope.b().at().x - hatch.getX(), 1e-6);
				level.setBlockAndUpdate(slab, Blocks.TORCH.defaultBlockState());
			} else if (t == 9) {
				lost(test, rope, Loss.UNHOOKED);
				test.succeed();
			}
		});
	}

	/** Между двумя столбами далеко в мире верёвка никого не держит — и чанков тоже: они уходят, а с ними и она, пока их не загрузят снова. */
	@GameTest(maxTicks = 1200)
	public void a_rope_between_posts_holds_no_chunks(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		BlockPos from = new BlockPos(40_008, 80, at(test, 0, 0, 0).getZ() + 8_000), to = from.offset(20, 0, 0);
		List<ChunkPos> chunks = ChunkPos.rangeClosed(new ChunkPos(from.offset(-16, 0, -16)), new ChunkPos(to.offset(16, 0, 16))).toList();
		chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, true));
		Rope[] rope = {null};
		int[] step = {0, 0};
		play(test, t -> {
			boolean near = chunks.stream().allMatch(chunk -> level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null);
			boolean gone = level.getChunkSource().getChunkNow(from.getX() >> 4, from.getZ() >> 4) == null && level.getChunkSource().getChunkNow(to.getX() >> 4, to.getZ() >> 4) == null;
			switch (step[0]) {
				case 0 -> {
					if (near) {
						for (BlockPos post : List.of(from, to)) {
							level.setBlockAndUpdate(post, POST.defaultBlockState());
						}
						rope[0] = Rope.tie(Hook.block(from), Hook.block(to)).add(level);
						step[0]++;
					}
				}
				case 1 -> {
					if (rope[0].works()) {
						chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
						step[0]++;
					}
				}
				case 2 -> {
					// ушли и не вернулись: движок не зовёт их обратно
					step[1] = gone ? step[1] + 1 : 0;
					if (step[1] == 60) {
						check(test, rope[0].exists() && !rope[0].works(), "мира вокруг нет, а она работает");
						chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, true));
						step[0]++;
					}
				}
				case 3 -> {
					if (rope[0].works()) {
						lost(test, rope[0]);
						rope[0].remove();
						lost(test, rope[0], Loss.REMOVED);
						chunks.forEach(chunk -> level.setChunkForced(chunk.x, chunk.z, false));
						test.succeed();
					}
				}
				default -> throw new IllegalStateException();
			}
		});
	}

	// руками

	/** Щёлкает тем, что в руке, по этой точке. */
	private static void click(GameTestHelper test, ServerPlayer player, Vec3 target) {
		player.gameMode.useItemOn(player, test.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, look(player, target));
	}

	private static ServerPlayer rigger(GameTestHelper test, GameType mode, ItemStack tool, double x, double y, double z) {
		ServerPlayer player = guest(test, mode);
		put(player, place(test, x, y, z));
		player.setItemInHand(InteractionHand.MAIN_HAND, tool);
		return player;
	}

	/** Обошёл с концом в руке столб — и верёвка вокруг столба, а завязал второй конец — потратил моток. Взявшись за узел, получит его назад. */
	@GameTest(maxTicks = 100)
	public void a_player_ties_what_he_walked_around(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		test.setBlock(1, 1, 1, POST);
		test.setBlock(6, 1, 1, Blocks.STONE_BRICKS);
		fill(test, 3, 1, 3, 3, 3, 3, Blocks.STONE_BRICKS);
		BlockPos post = at(test, 1, 1, 1), stone = at(test, 6, 1, 1);
		ServerPlayer player = rigger(test, GameType.SURVIVAL, new ItemStack(Contents.ROPE, 2), 1.5, 1, 3);
		List<Vec3> way = List.of(new Vec3(1.5, 1, 3), new Vec3(1.5, 1, 4), new Vec3(1.8, 1, 5.2), new Vec3(3.5, 1, 5.5), new Vec3(5.2, 1, 5.2), new Vec3(5.5, 1, 4), new Vec3(5.5, 1, 3));
		Rope[] rope = {null};
		play(test, t -> {
			if (t == 2) {
				click(test, player, place(test, 1.5, 1.8, 1.5));
				check(test, rigging(test).holds(player) && player.getMainHandItem().getCount() == 2, "первый узел не завязался");
			} else if (t > 4 && t <= 4 + way.size() * 2) {
				put(player, place(test, way.get((t - 5) / 2).x, way.get((t - 5) / 2).y, way.get((t - 5) / 2).z));
			} else if (t == 25) {
				click(test, player, place(test, 6.5, 1.5, 2));
				check(test, !rigging(test).holds(player) && player.getMainHandItem().getCount() == 1, "второй узел не завязался");
				List<Rope> tied = Rope.at(level, post);
				check(test, tied.size() == 1 && tied.equals(Rope.at(level, stone)), "к столбу привязано %s, к камню %s", tied, Rope.at(level, stone));
				rope[0] = tied.getFirst();
			} else if (t == 30) {
				// от столба к дальним углам колонны, вокруг неё — и к камню
				List<Vec3> path = rope[0].path();
				check(test, rope[0].works() && path.size() == 4, "верёвка идёт %s", path);
				check(test, path.get(1).distanceTo(place(test, 3 - THICK, path.get(1).y - post.getY() + 1, 4 + THICK)) < 0.01 && path.get(2).distanceTo(place(test, 4 + THICK, path.get(2).y - post.getY() + 1, 4 + THICK)) < 0.01,
						"вокруг колонны идёт %s", path);
				near(test, "запас", rope[0].span() * 1.02 + 0.1, rope[0].length(), 0.02);
				rigging(test).touch(player, new RopeTouchPayload(Act.TAKE, ((ServerRope) rope[0]).thread(), rope[0].path().getLast()));
				check(test, rigging(test).holds(player) && !rope[0].exists() && player.getMainHandItem().getCount() == 2, "узел не дался");
			} else if (t == 33) {
				lost(test, rope[0], Loss.UNHOOKED);
				// щелчок по тому же столбу сматывает всё обратно
				put(player, place(test, 1.5, 1, 3));
				click(test, player, place(test, 1.5, 1.8, 1.5));
				check(test, !rigging(test).holds(player) && player.getMainHandItem().getCount() == 2 && Rope.at(level, post).isEmpty(), "не смоталась");
				check(test, coils(test).isEmpty(), "лишних мотков %d", coils(test).size());
				leave(player);
				test.succeed();
			}
		});
	}

	/** Моток не бесконечный: дальше шестидесяти четырёх блоков конец выскальзывает, и ничего не потрачено. Пропал столб — конец тоже ни при чём. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_coil_runs_out(GameTestHelper test) {
		test.setBlock(2, 1, 2, POST);
		test.setBlock(5, 1, 2, POST);
		ServerPlayer player = rigger(test, GameType.CREATIVE, new ItemStack(Contents.ROPE), 3.5, 1, 4);
		play(test, t -> {
			if (t == 2) {
				click(test, player, place(test, 2.5, 1.8, 2.5));
			} else if (t == 4) {
				put(player, place(test, 3.5, 50, 4));
			} else if (t == 6) {
				check(test, rigging(test).holds(player), "пятьдесят блоков — ещё не весь моток");
				put(player, place(test, 3.5, 70, 4));
			} else if (t == 8) {
				check(test, !rigging(test).holds(player), "шестьдесят девять блоков из мотка в шестьдесят четыре");
				put(player, place(test, 3.5, 1, 4));
				click(test, player, place(test, 5.5, 1.8, 2.5));
				check(test, rigging(test).holds(player), "второй раз не вяжет");
			} else if (t == 10) {
				test.setBlock(5, 1, 2, Blocks.AIR);
			} else if (t == 13) {
				check(test, !rigging(test).holds(player) && player.getMainHandItem().getCount() == 1 && coils(test).isEmpty(), "столба нет, а верёвка есть");
				leave(player);
				test.succeed();
			}
		});
	}

	/** Руками поднимут каменный блок, а железный — нет. Отпустили кнопку — груз остался, где был; травят — опускается. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void hands_haul_what_they_can(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		fill(test, 1, 6, 3, 6, 6, 3, Blocks.STONE_BRICKS);
		test.setBlock(2, 1, 3, Blocks.STONE_BRICKS);
		test.setBlock(5, 1, 3, Blocks.IRON_BLOCK);
		ServerConstruct stone = assemble(test, 2, 1, 3, 2, 1, 3), iron = assemble(test, 5, 1, 3, 5, 1, 3);
		Rope light = Rope.tie(Hook.block(at(test, 2, 6, 3), Direction.DOWN), Hook.block(only(stone), Direction.UP)).add(level);
		Rope heavy = Rope.tie(Hook.block(at(test, 5, 6, 3), Direction.DOWN), Hook.block(only(iron), Direction.UP)).add(level);
		ServerPlayer player = rigger(test, GameType.SURVIVAL, ItemStack.EMPTY, 3.5, 1, 5);
		double floor = place(test, 0, 1.5, 0).y;
		double[] high = {0};
		live(test, stone, t -> {
			if (t >= 10 && t < 60 && t % 4 == 0 || t >= 100 && t < 120 && t % 4 == 0) {
				for (Rope rope : List.of(light, heavy)) {
					rigging(test).touch(player, new RopeTouchPayload(t < 60 ? Act.HAUL : Act.SLACK, ((ServerRope) rope).thread(), rope.path().getFirst().lerp(rope.path().getLast(), 0.8)));
				}
			}
			if (t == 80) {
				high[0] = stone.toWorld(only(stone)).y - floor;
				// запас в 0,18 блока выбран, дальше — 1,25 блока в секунду
				check(test, high[0] > 1.8 && high[0] < 3.2, "за две с половиной секунды подняли на %.2f", high[0]);
				near(test, "железо", 0, iron.toWorld(only(iron)).y - floor, 0.01);
				check(test, heavy.tension() > 35_000 && heavy.tension() < 45_000, "железо тянут с силой %.0f Н", heavy.tension());
			} else if (t == 98) {
				near(test, "держит тормоз", high[0], stone.toWorld(only(stone)).y - floor, 0.01);
			} else if (t == 130) {
				double low = stone.toWorld(only(stone)).y - floor;
				check(test, low < high[0] - 0.8, "не опустилось: было %.2f, стало %.2f", high[0], low);
				leave(player);
				test.succeed();
			}
		});
	}

	/** Палкой верёвку не перерезать, до далёкой не дотянуться, а ножницы режут — и моток падает к ногам. Закреплённой не страшно ничего. */
	@GameTest(maxTicks = 40)
	public void shears_cut_a_rope(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		for (int x : new int[] {1, 6}) {
			fill(test, x, 1, 2, x, 3, 2, POST);
		}
		Rope rope = Rope.tie(Hook.block(at(test, 1, 2, 2)), Hook.block(at(test, 6, 2, 2))).drops(new ItemStack(Contents.ROPE)).strength(1e6).add(level);
		Rope fixed = Rope.tie(Hook.block(at(test, 1, 3, 2)), Hook.block(at(test, 6, 3, 2))).drops(new ItemStack(Contents.ROPE)).fixed().add(level);
		ServerPlayer player = rigger(test, GameType.SURVIVAL, new ItemStack(Items.STICK), 3.5, 1, 4);
		play(test, t -> {
			if (t == 4) {
				Vec3 middle = place(test, 3.5, 2.5, 2.5);
				Runnable cut = () -> {
					for (Rope one : List.of(rope, fixed)) {
						rigging(test).touch(player, new RopeTouchPayload(Act.CUT, ((ServerRope) one).thread(), middle));
					}
				};
				cut.run();
				check(test, rope.exists() && fixed.exists(), "палка режет");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				for (Vec3 wrong : List.of(middle.add(0, 5, 0), middle.add(40, 0, 0), new Vec3(Double.NaN, 0, 0))) {
					rigging(test).touch(player, new RopeTouchPayload(Act.CUT, ((ServerRope) rope).thread(), wrong));
				}
				check(test, rope.exists() && player.getMainHandItem().getDamageValue() == 0, "режет там, где её нет");
				cut.run();
				check(test, !rope.exists() && fixed.exists() && player.getMainHandItem().getDamageValue() == 1, "ножницы: верёвка %s, закреплённая %s", rope, fixed);
			} else if (t == 6) {
				lost(test, rope, Loss.CUT);
				check(test, coils(test).size() == 1 && coils(test).getFirst().distanceTo(player) < 1.5, "мотков %d", coils(test).size());
				leave(player);
				test.succeed();
			}
		});
	}

	/** Огонь пережигает верёвку не сразу, а моток падает у того конца, что дальше от огня. */
	@GameTest(maxTicks = 200)
	public void fire_burns_a_rope_through(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		Shipyard.floor(test);
		for (int x : new int[] {1, 6}) {
			fill(test, x, 1, 2, x, 2, 2, POST);
			fill(test, x, 1, 5, x, 2, 5, POST);
		}
		for (int z : new int[] {2, 5}) {
			test.setBlock(5, 1, z, Blocks.NETHERRACK);
			test.setBlock(5, 2, z, Blocks.FIRE);
		}
		Rope rope = Rope.tie(Hook.block(at(test, 1, 2, 2)), Hook.block(at(test, 6, 2, 2))).drops(new ItemStack(Contents.ROPE)).strength(1e6).add(level);
		Rope fixed = Rope.tie(Hook.block(at(test, 1, 2, 5)), Hook.block(at(test, 6, 2, 5))).drops(new ItemStack(Contents.ROPE)).fixed().add(level);
		play(test, t -> {
			if (t == 30) {
				check(test, rope.exists(), "сгорела, едва коснувшись огня");
			} else if (t == 90) {
				check(test, !rope.exists() && fixed.exists(), "в огне: верёвка %s, закреплённая %s", rope, fixed);
				lost(test, rope, Loss.CUT);
				// от самого узла игра подбрасывает вещь в случайную сторону
				List<Double> coils = coils(test).stream().map(one -> one.getX() - place(test, 0, 0, 0).x).toList();
				check(test, coils.size() == 1 && coils.getFirst() < 4, "мотки упали на %s", coils);
				test.succeed();
			}
		});
	}
}
