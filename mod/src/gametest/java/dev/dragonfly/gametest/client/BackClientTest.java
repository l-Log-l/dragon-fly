package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.gametest.Shipyard;
import dev.dragonfly.gametest.mixin.ServerGamePacketListenerImplAccessor;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;

/**
 * Игрок улетел и вернулся, погиб и ожил, ушёл в Незер и пришёл назад, а корабль всё это время жил на сервере под тем же номером. Палуба
 * должна держать, а стена — не пускать, как и раньше. А если корабля больше нет, на экране его остаться не должно.
 */
public class BackClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private TestServerContext server;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("back")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			for (String command : List.of("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode survival @a", "forceload add 0 0 8 8", "tp @a 4.5 -57 2.5 0 0",
					"fill 0 -60 0 8 -60 8 oak_planks", "fill 0 -59 0 8 -58 8 spruce_planks", "fill 0 -57 8 8 -55 8 oak_log",
					"summon item_frame 4 -55 7 {Facing:2b,Item:{id:\"minecraft:compass\"}}")) {
				server.runCommand(command);
			}
			context.waitTicks(20);
			server.runCommand("construct assemble 0 -60 0 8 -55 8");
			long id = whole();
			stands("с самого начала", id);

			for (int visit = 1; visit <= 3; visit++) {
				server.runCommand("tp @a 1000 -60 1000 0 0");
				context.waitFor(client -> ClientConstructs.of(client.level).isEmpty(), 400);
				context.waitTicks(10);
				check(server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).get(id) != null), "корабль должен был остаться на сервере, а его там нет");
				if (visit == 1) {
					// сперва рядом: корабль придёт раньше, чем на него ступят
					server.runCommand("tp @a 4.5 -60 -6.5 0 0");
					check(whole() == id, "вернулся не тот корабль");
				}
				server.runCommand("tp @a 4.5 -57 2.5 0 0");
				check(whole() == id, "вернулся не тот корабль");
				stands("после возвращения " + visit, id);
			}

			// погиб и ожил на той же палубе
			home(new BlockPos(4, -57, 2));
			dies();
			revives();
			check(whole() == id, "ожил не у того корабля");
			stands("после смерти", id);

			// смотрел на экран смерти, пока корабль не лёг на диск: поднимется он уже под другим номером
			server.runCommand("forceload remove all");
			dies();
			for (int t = 0; !server.computeOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).isEmpty()); t++) {
				check(t < 400, "рядом никого, а корабль на диск не лёг");
				context.waitTick();
			}
			revives();
			long id2 = whole();
			check(id2 != id, "корабль поднялся с диска под прежним номером");
			stands("после долгой смерти", id2);
			server.runCommand("forceload add 0 0 8 8");

			for (boolean once : new boolean[] {false, true}) {
				server.runCommand("execute in minecraft:the_nether run tp @a 0 200 0");
				if (!once) {
					context.waitFor(client -> client.level.dimension() == Level.NETHER && client.player.connection.hasClientLoaded(), 400);
				}
				server.runCommand("execute in minecraft:overworld run tp @a 4.5 -57 2.5 0 0");
				context.waitFor(client -> client.level.dimension() == Level.OVERWORLD && client.player.connection.hasClientLoaded(), 400);
				check(whole() == id2, "вернулся из Незера не к тому кораблю");
				stands(once ? "после Незера, туда и обратно за тик" : "после Незера", id2);
			}

			// движок игрока потерял корабль, а следующий приказ не понял: дальше чинит себя сам
			EngineWorld torn = context.computeOnClient(client -> {
				EngineWorld engine = ClientConstructs.of(client.level).engine();
				engine.orders().remove(id2);
				engine.orders().remove(id2);
				return engine;
			});
			context.waitTicks(2);
			check(context.computeOnClient(client -> ClientConstructs.of(client.level).engine() != torn), "движок игрока пропустил приказ, а этого никто не заметил");
			stands("после починки", id2);
			context.takeScreenshot("back-0");

			// ожил далеко отсюда: видеть корабль он больше не может
			List<ChunkPos> chunks = server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).columns().longStream().mapToObj(ChunkPos::new).toList());
			home(new BlockPos(1000, -60, 1000));
			dies();
			revives();
			forgotten("ожил далеко", chunks);

			// корабля не стало, пока игрок был мёртв: сразу или когда игра о погибшем уже забыла
			for (int later : new int[] {0, 40}) {
				server.runCommand("tp @a 4.5 -57 2.5 0 0");
				context.waitTicks(20);
				if (later > 0) {
					server.runCommand("fill 0 -60 0 8 -60 8 oak_planks");
					server.runCommand("construct assemble 0 -60 0 8 -60 8");
				}
				whole();
				dies();
				context.waitTicks(later);
				chunks = server.computeOnServer(minecraft -> Deck.of(minecraft.overworld()).columns().longStream().mapToObj(ChunkPos::new).toList());
				server.runOnServer(minecraft -> Shipyard.scrap(Deck.of(minecraft.overworld())));
				forgotten("корабль пропал через %d тиков после смерти".formatted(later), chunks);
				revives();
				forgotten("ожил, когда корабля уже нет", chunks);
			}
		}
	}

	private void home(BlockPos pos) {
		server.runOnServer(minecraft -> minecraft.getPlayerList().getPlayers().getFirst()
				.setRespawnPosition(new ServerPlayer.RespawnConfig(LevelData.RespawnData.of(Level.OVERWORLD, pos, 0, 0), true), false));
	}

	private void dies() {
		server.runCommand("kill @a");
		context.waitFor(client -> !client.player.isAlive());
	}

	private void revives() {
		context.runOnClient(client -> client.player.respawn());
		context.waitFor(client -> client.player.isAlive() && client.player.connection.hasClientLoaded(), 400);
	}

	/** Ни корабля, ни его чанков у игрока больше нет. */
	private void forgotten(String when, List<ChunkPos> chunks) {
		context.waitTicks(20);
		context.runOnClient(client -> {
			ClientConstructs constructs = ClientConstructs.of(client.level);
			check(constructs.isEmpty(), "%s, а корабль остался на экране", when);
			check(chunks.stream().allMatch(chunk -> constructs.chunk(chunk.x, chunk.z) == null), "%s, а чанки корабля остались у игрока", when);
		});
	}

	/** Ждёт, пока корабль не придёт весь. */
	private long whole() {
		context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty() && Deck.of(client).whole(), 400);
		return context.computeOnClient(client -> Deck.of(client).id);
	}

	/** Стоит на палубе, идёт в стену и возвращается. Сервер с этим согласен: ни разу его не переставил. */
	private void stands(String when, long id) {
		context.waitTicks(20);
		int teleports = teleports();
		on(when + ", стоит", id, 2.5, 0.1);
		context.getInput().holdKeyFor(options -> options.keyUp, 30);
		context.waitTicks(10);
		on(when + ", дошёл до стены", id, 7.7, 0.01);
		context.getInput().holdKeyFor(options -> options.keyDown, 20);
		context.waitTicks(10);
		check(teleports() == teleports, "%s: сервер переставлял игрока %d раз", when, teleports() - teleports);
		server.runCommand("tp @a 4.5 -57 2.5 0 0");
		context.waitTicks(3);
	}

	private void on(String when, long id, double z, double close) {
		Vec3 feet = context.computeOnClient(client -> {
			ClientConstruct ship = Deck.of(client);
			check(Ride.host(client.player) == ship && ship.id == id && client.player.onGround(), "%s: игрок в %s, и под ним не палуба", when, client.player.position());
			int frames = 0;
			for (Entity entity : client.level.entitiesForRendering()) {
				frames += entity instanceof ItemFrame ? 1 : 0;
			}
			check(frames == 1, "%s: рамка на стене одна, а игрок видит %d", when, frames);
			return Deck.sole(ship, client.player);
		});
		check(Math.abs(feet.y - Math.rint(feet.y)) < 0.01, "%s: игрок стоит на высоте %.3f", when, feet.y);
		check(Math.abs(feet.z - Math.floor(feet.z) - (z - Math.floor(z))) < close, "%s: игрок стоит в %.3f вместо %.3f", when, feet.z, z);
	}

	private int teleports() {
		return server.computeOnServer(minecraft -> ((ServerGamePacketListenerImplAccessor) minecraft.getPlayerList().getPlayers().getFirst().connection).dragonfly$teleports());
	}
}
