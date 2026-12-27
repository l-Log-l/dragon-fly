package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.gametest.Shipyard;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Блоки, которые игра рисует не сеткой, а отдельно: сундуки всех видов, полки, статуи, знамёна. На корабле каждый выглядит так же, как в мире, —
 * и собранный вместе с кораблём, и поставленный на него рукой.
 */
public class KindsClientTest implements FabricClientGameTest {
	/** Ряды лесенкой, снизу вверх. Блоки ряда стоят через один, пары — рядом. */
	private static final String[][] ROWS = {
			{"chest[facing=south]", "trapped_chest[facing=south]", "ender_chest[facing=south]", "copper_chest[facing=south]", "exposed_copper_chest[facing=south]",
					"weathered_copper_chest[facing=south]", "oxidized_copper_chest[facing=south]", "waxed_copper_chest[facing=south]", "waxed_exposed_copper_chest[facing=south]",
					"waxed_weathered_copper_chest[facing=south]", "waxed_oxidized_copper_chest[facing=south]", "barrel[facing=south]"},
			{"chest[facing=south] 2", "trapped_chest[facing=south] 2", "copper_chest[facing=south] 2", "exposed_copper_chest[facing=south] 2", "weathered_copper_chest[facing=south] 2",
					"oxidized_copper_chest[facing=south] 2", "waxed_oxidized_copper_chest[facing=south] 2", "red_bed[facing=east] 2"},
			{"purple_shulker_box", "red_shulker_box[facing=south]", "copper_golem_statue[facing=south]", "oxidized_copper_golem_statue[facing=south,copper_golem_pose=star]", "decorated_pot[facing=south]",
					"lectern[facing=south,has_book=true]{Book:{id:\"minecraft:written_book\",count:1}}", "enchanting_table", "bell[facing=south]", "conduit[waterlogged=false]", "skeleton_skull[rotation=8]",
					"red_banner[rotation=0]", "oak_sign[rotation=0]{front_text:{messages:['Dragon','Fly','','']}}"},
			{"oak_shelf[facing=south]{Items:[{Slot:0b,id:\"minecraft:diamond_sword\",count:1},{Slot:2b,id:\"minecraft:apple\",count:1}]}",
					"campfire[lit=false]{Items:[{Slot:0b,id:\"minecraft:beef\",count:1}]}", "spawner{SpawnData:{entity:{id:\"minecraft:pig\"}}}", "trial_spawner", "vault[facing=south]",
					"suspicious_sand", "oak_hanging_sign[rotation=0]", "beacon", "end_portal_frame[facing=south]", "dragon_head[rotation=8]", "piglin_head[rotation=8]", "creaking_heart"}};
	private static final int GROUND = -60;

	/** Один блок сцены: как назван, где стоит и сколько клеток занимает. */
	private record Kind(String name, int row, int x, int wide) {
		BlockPos pos() {
			return new BlockPos(x, GROUND + 1 + 2 * row, -3 * row);
		}
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("kinds")) {
			return;
		}
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			List<Kind> kinds = build(server);
			context.runOnClient(client -> client.options.hideGui = true);
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			// книга стола, маяк и мобы в клетках движутся сами: время стоит, и в мире, и на корабле они в одной позе
			server.runCommand("tick freeze");
			context.waitTicks(5);
			List<Path> world = shots(context, server, "world");
			List<List<int[]>> places = new ArrayList<>();
			for (int i = 0; i < world.size(); i++) {
				view(server, i);
				context.waitTicks(3);
				places.add(places(context, kinds));
			}

			server.runCommand("construct assemble 0 %d -9 23 %d 0".formatted(GROUND, GROUND + 9));
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			context.waitTicks(20);
			context.waitFor(client -> Deck.of(client).model.fresh() && Deck.of(client).light.fresh());
			whole(context);
			List<Path> ship = shots(context, server, "ship");
			List<String> odd = new ArrayList<>();
			for (int i = 0; i < world.size(); i++) {
				List<int[]> here = places.get(i);
				for (int k = 0; k < kinds.size(); k++) {
					if (here.get(k) != null) {
						double much = differ(world.get(i), ship.get(i), here.get(k));
						System.out.printf("ВИДЫ: %-60s кадр %d, разница %.2f%n", kinds.get(k).name, i, much);
						if (much > 6) {
							odd.add("%s: %.1f".formatted(kinds.get(k).name, much));
						}
					}
				}
			}

			server.runCommand("tick unfreeze");
			// один сундук сам по себе, другой — вплотную к такому же: сходятся в пару
			server.runCommand("gamemode creative @a");
			server.runCommand("give @a copper_chest 2");
			for (int x : new int[] {23, 7}) {
				hand(context, server, x);
			}

			server.runCommand("tp @a 12 -42 16 180 28");
			Deck deck = new Deck(context, server);
			deck.steer(new Vec3(0, 6, 0), new Vec3(0.4, 0.3, 0.2), 30);
			context.takeScreenshot("kinds-flight");
			check(odd.isEmpty(), "выглядят не так, как в мире: %s", odd);
			System.out.println("ВИДЫ: все на месте, " + kinds.size());
		}
	}

	/** У каждого блока корабля, которому она положена, есть своя сущность: без неё игра его не нарисует. */
	private static void whole(ClientGameTestContext context) {
		List<String> empty = context.computeOnClient(client -> {
			List<String> gone = new ArrayList<>();
			for (BlockPos pos : Shipyard.cells(Deck.of(client))) {
				if (client.level.getBlockState(pos).hasBlockEntity()) {
					BlockEntity entity = client.level.getBlockEntity(pos);
					if (entity == null || !entity.isValidBlockState(client.level.getBlockState(pos))) {
						gone.add(client.level.getBlockState(pos).toString());
					}
				}
			}
			return gone;
		});
		check(empty.isEmpty(), "без своей сущности: %s", empty);
	}

	/** Игрок ставит медный сундук на палубу, и там, где его не было, он виден. */
	private static void hand(ClientGameTestContext context, TestServerContext server, int x) {
		server.runCommand("tp @a %s %d 3.4 180 0".formatted(x + 0.5, GROUND));
		context.waitTicks(5);
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(x + 0.5, GROUND + 1, 0.5)));
		context.waitTicks(3);
		int before = context.computeOnClient(KindsClientTest::copper);
		Path bare = context.takeScreenshot("kinds-hand-%d-before".formatted(x));
		context.getInput().pressKey(options -> options.keyUse);
		context.waitFor(client -> copper(client) == before + 1 && Deck.of(client).model.fresh() && Deck.of(client).light.fresh());
		context.waitTicks(10);
		whole(context);
		double much = differ(bare, context.takeScreenshot("kinds-hand-%d-after".formatted(x)), context.computeOnClient(client -> place(client, new BlockPos(x, GROUND + 1, 0), 1)));
		System.out.printf("ВИДЫ: поставленный рукой у x = %d изменил кадр на %.1f%n", x, much);
		check(much > 15, "поставленный рукой медный сундук не виден: разница %.1f", much);
	}

	private static int copper(Minecraft client) {
		int count = 0;
		for (BlockPos pos : Shipyard.cells(Deck.of(client))) {
			count += client.level.getBlockState(pos).is(Blocks.COPPER_CHEST) ? 1 : 0;
		}
		return count;
	}

	private static List<Kind> build(TestServerContext server) {
		for (String command : new String[] {"gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode spectator @a",
				"fill 0 %d -9 23 %d 0 smooth_stone".formatted(GROUND, GROUND)}) {
			server.runCommand(command);
		}
		List<Kind> kinds = new ArrayList<>();
		for (int row = 0; row < ROWS.length; row++) {
			if (row > 0) {
				server.runCommand("fill 0 %d %d 23 %d %d smooth_stone".formatted(GROUND + 1, -3 * row, GROUND + 2 * row, -3 * row));
			}
			int x = 0;
			for (String text : ROWS[row]) {
				boolean pair = text.endsWith(" 2");
				String block = pair ? text.substring(0, text.length() - 2) : text;
				Kind kind = new Kind(text, row, x, pair ? 2 : 1);
				BlockPos pos = kind.pos();
				if (block.contains("_bed")) {
					put(server, pos, block.replace("]", ",part=foot]"));
					put(server, pos.east(), block.replace("]", ",part=head]"));
				} else if (pair) {
					put(server, pos, block);
					put(server, pos.east(), block.replace("]", ",type=left]"));
				} else {
					put(server, pos, block);
				}
				if (block.contains("hanging")) {
					put(server, pos.above(), "smooth_stone");
				}
				kinds.add(kind);
				x += pair ? 3 : 2;
			}
		}
		return kinds;
	}

	private static void put(TestServerContext server, BlockPos pos, String block) {
		server.runCommand("setblock %d %d %d %s".formatted(pos.getX(), pos.getY(), pos.getZ(), block));
	}

	/** Каждый ряд снимают с двух мест: слева и справа. */
	private static void view(TestServerContext server, int shot) {
		int row = shot / 2;
		server.runCommand("tp @a %s %s %s 180 14".formatted(shot % 2 == 0 ? 6 : 18, GROUND + 1.6 + 2 * row, 6.5 - 3 * row));
	}

	private static List<Path> shots(ClientGameTestContext context, TestServerContext server, String name) {
		List<Path> shots = new ArrayList<>();
		for (int i = 0; i < ROWS.length * 2; i++) {
			view(server, i);
			context.waitTicks(3);
			shots.add(context.takeScreenshot("kinds-%d-%s".formatted(i, name)));
		}
		return shots;
	}

	/** Где каждый блок на этом кадре: левый верхний угол и размер, точек; {@code null} — не виден целиком или это не его ряд. */
	private static List<int[]> places(ClientGameTestContext context, List<Kind> kinds) {
		return context.computeOnClient(client -> {
			List<int[]> places = new ArrayList<>();
			int row = (int) Math.round((client.player.getY() - GROUND - 1.6) / 2);
			for (Kind kind : kinds) {
				places.add(kind.row == row ? place(client, kind.pos(), kind.wide) : null);
			}
			return places;
		});
	}

	/** Где на экране этот блок; {@code null} — не виден целиком. */
	private static int[] place(Minecraft client, BlockPos pos, int cells) {
		int wide = client.getWindow().getWidth(), high = client.getWindow().getHeight();
		double left = 1e9, right = -1e9, top = 1e9, bottom = -1e9;
		for (int corner = 0; corner < 8; corner++) {
			Vec3 at = client.gameRenderer.projectPointToScreen(new Vec3(pos.getX() + (corner & 1) * cells, pos.getY() + (corner >> 1 & 1), pos.getZ() + (corner >> 2)));
			left = Math.min(left, (at.x + 1) / 2 * wide);
			right = Math.max(right, (at.x + 1) / 2 * wide);
			top = Math.min(top, (1 - at.y) / 2 * high);
			bottom = Math.max(bottom, (1 - at.y) / 2 * high);
		}
		return left >= 0 && right < wide && top >= 0 && bottom < high ? new int[] {(int) left, (int) top, (int) (right - left), (int) (bottom - top)} : null;
	}

	/** Средняя разница этого места на двух кадрах, из 255. */
	private static double differ(Path one, Path other, int[] place) {
		try {
			BufferedImage a = ImageIO.read(one.toFile()), b = ImageIO.read(other.toFile());
			long total = 0;
			for (int x = place[0]; x < place[0] + place[2]; x++) {
				for (int y = place[1]; y < place[1] + place[3]; y++) {
					int p = a.getRGB(x, y), q = b.getRGB(x, y);
					for (int shift = 0; shift < 24; shift += 8) {
						total += Math.abs((p >> shift & 255) - (q >> shift & 255));
					}
				}
			}
			return total / 3.0 / place[2] / place[3];
		} catch (IOException problem) {
			throw new UncheckedIOException(problem);
		}
	}
}
