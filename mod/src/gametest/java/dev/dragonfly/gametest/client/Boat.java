package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.content.Contents;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Рыбацкая лодка со стапелем, склеенная из трёх областей: корпус, нос и мачта с парусом. */
record Boat(ClientGameTestContext context, TestServerContext server) {
	static final BlockPos CRADLE = new BlockPos(1, -56, 2);

	void run(String... commands) {
		for (String command : commands) {
			server.runCommand(command);
		}
	}

	/** На ней есть всё, что волна должна уносить вместе с блоками: сундук, рамка, знамя, ковёр, факел. */
	void build() {
		run("fill 0 -60 0 11 -58 4 spruce_planks", "fill 1 -59 1 10 -58 3 air", "fill 0 -57 0 11 -57 4 oak_planks", "fill 12 -59 1 13 -57 3 spruce_planks", "fill 14 -58 2 15 -57 2 stripped_spruce_log[axis=x]",
				"fill 0 -56 0 11 -56 4 oak_fence", "fill 1 -56 1 11 -56 3 air", "fill 12 -56 1 12 -56 3 oak_fence", "fill 6 -56 2 6 -49 2 stripped_spruce_log", "fill 6 -54 0 6 -50 4 white_wool", "fill 6 -52 0 6 -52 4 red_wool",
				"setblock 6 -55 2 stripped_spruce_log", "setblock 1 -56 3 chest[facing=east]", "setblock 2 -56 1 barrel[facing=up]", "setblock 9 -56 1 lantern", "fill 8 -56 2 10 -56 2 red_carpet", "setblock 0 -55 0 lantern", "setblock 0 -55 4 lantern",
				"setblock 4 -56 1 oak_stairs[facing=west]", "setblock 4 -56 3 oak_slab", "setblock 3 -57 0 glass", "setblock 5 -56 2 wall_torch[facing=west]", "setblock 6 -48 2 oak_fence", "setblock 6 -47 2 red_banner",
				"setblock %d %d %d dragonfly:cradle".formatted(CRADLE.getX(), CRADLE.getY(), CRADLE.getZ()), "summon item_frame 8 -58 5 {Facing:3b,Item:{id:\"minecraft:compass\"}}");
		glue(0, -60, 0, 11, -55, 4);
		glue(12, -59, 1, 15, -56, 3);
		glue(6, -54, 0, 6, -47, 4);
	}

	/** Маленький домик с килем и без клея. */
	void cabin() {
		run("fill 0 -60 0 6 -60 4 oak_planks", "fill 0 -59 0 6 -56 4 stripped_oak_log", "fill 1 -59 1 5 -57 3 air", "setblock 3 -59 4 oak_door[facing=north,half=lower]", "setblock 3 -58 4 oak_door[facing=north,half=upper]",
				"fill 1 -58 4 1 -58 4 glass_pane[east=true,west=true]", "setblock 5 -58 4 glass_pane[east=true,west=true]", "fill 0 -55 0 6 -55 4 bricks", "fill 1 -54 1 5 -54 3 bricks", "setblock 5 -53 2 campfire", "setblock 3 -59 2 dragonfly:keel");
	}

	void glue(int x1, int y1, int z1, int x2, int y2, int z2) {
		Patch patch = Patch.of(new BlockPos(x1, y1, z1), new BlockPos(x2, y2, z2));
		check(server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).glue(patch)), "не клеится: %s", patch);
	}

	int areas() {
		return server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).glue().all().size());
	}

	void look(Vec3 at) {
		context.waitTicks(2);
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, at));
	}

	/** Щёлкает по стапелю, где бы он сейчас ни был. */
	void press() {
		press(Contents.CRADLE, CRADLE);
	}

	/** Щёлкает по стапелю или килю: на берегу он здесь, а на корабле его ещё надо найти. */
	void press(Block block, BlockPos ashore) {
		server.runOnServer(minecraft -> {
			ServerLevel level = minecraft.overworld();
			ServerPlayer player = minecraft.getPlayerList().getPlayers().getFirst();
			BlockPos pos = ashore;
			for (ServerConstruct ship : ServerConstructs.of(level).all()) {
				pos = BlockPos.of(ship.cells().longStream().filter(cell -> level.getBlockState(BlockPos.of(cell)).is(block)).findFirst().orElseThrow());
			}
			BlockState state = level.getBlockState(pos);
			check(state.is(block), "здесь не %s, а %s", block, state);
			state.useWithoutItem(level, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
		});
	}

	/** Сколько секунд идёт волна; -1 — корабля нет, 0 — волны на нём нет. */
	double wave() {
		return context.computeOnClient(Boat::wave);
	}

	static double wave(Minecraft client) {
		ClientConstructs constructs = ClientConstructs.of(client.level);
		return constructs.isEmpty() ? -1 : Deck.of(client).ripple() == null ? 0 : Deck.of(client).ripple().time(constructs.now());
	}

	List<Film.Shot> film(String name, int ticks, int frames) {
		Film film = new Film(context, name, Boat::wave);
		for (int i = 0; i < ticks; i++) {
			film.tick(frames);
		}
		List<Film.Shot> shots = film.develop();
		System.out.printf("ВОЛНА: %s — кадров %d, часы:%s%n", name, shots.size(),
				shots.stream().map(shot -> String.format(Locale.ROOT, " %.2f", shot.time())).collect(Collectors.joining()));
		return shots;
	}

	/** Пока волна не тронулась, на экране не должно меняться ничего: ни дыры на месте корабля, ни двух кораблей сразу, ни погасших ламп. */
	static void still(Path before, List<Film.Shot> shots) {
		same(before, shots.stream().takeWhile(shot -> shot.time() <= 0).toList());
	}

	/** Все эти кадры — такие же, как этот снимок. */
	static void same(Path before, List<Film.Shot> shots) {
		double[] changed = shots.stream().mapToDouble(shot -> Frames.changed(before, shot.file(), 1, 24)).toArray();
		System.out.printf("ВОЛНА: %s — сменилось, %%:%s%n", shots.isEmpty() ? "—" : shots.getFirst().file().getFileName(),
				Arrays.stream(changed).mapToObj(part -> String.format(Locale.ROOT, " %.2f", part * 100)).collect(Collectors.joining()));
		double most = Arrays.stream(changed).max().orElse(1);
		check(most < 0.02, "кадров %d, и в одном из них сменилось %.1f%% картинки", changed.length, most * 100);
	}
}
