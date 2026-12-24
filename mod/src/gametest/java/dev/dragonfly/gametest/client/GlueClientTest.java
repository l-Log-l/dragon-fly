package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Клей в руке игрока: он видит, что склеено и что поедет, обводит новое, а ударом снимает лишнее. */
public class GlueClientTest implements FabricClientGameTest {
	private ClientGameTestContext context;
	private Boat boat;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("glue")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			boat = new Boat(context, server);
			boat.run("gamerule minecraft:advance_time false", "time set 6000", "weather clear", "gamemode creative @a", "fill -3 -60 9 -1 -59 10 stone", "give @a dragonfly:glue",
					"setblock 0 -60 16 dragonfly:cradle", "setblock 2 -60 16 dragonfly:cradle[afloat=true]", "setblock 4 -60 16 dragonfly:keel");
			boat.build();
			boat.glue(-3, -60, 9, -1, -59, 10); // стапеля рядом нет
			context.runOnClient(client -> {
				client.player.getAbilities().flying = true;
				client.player.onUpdateAbilities();
			});
			boat.run("tp @a -6 -52 13.5 -140 24");
			context.waitTicks(20);
			context.waitFor(client -> client.levelRenderer.hasRenderedAllSections());
			context.takeScreenshot("glue-0-film");
			boat.run("time set 18000");
			context.waitTicks(5);
			context.takeScreenshot("glue-1-night");
			boat.run("time set 6000");

			// первый угол: кнопка зажата, но второй сам не отмечается
			boat.run("tp @a 2.5 -58.5 8.5");
			boat.look(new Vec3(0.5, -59.5, 5));
			context.waitTicks(3);
			context.getInput().holdKeyFor(options -> options.keyUse, 12);
			context.waitTicks(3);
			check(boat.areas() == 4, "областей %d: зажатая кнопка отметила и второй угол", boat.areas());
			boat.look(new Vec3(4.5, -56.5, 5));
			context.waitTicks(20);
			context.takeScreenshot("glue-2-next");
			context.getInput().pressKey(options -> options.keyUse);
			context.waitTicks(3);
			check(boat.areas() == 5, "областей %d: второй угол не склеил", boat.areas());

			// крадучись: вся постройка разом
			boat.look(new Vec3(2.5, -57.5, 5));
			context.getInput().holdKey(options -> options.keyShift);
			context.waitTicks(80);
			context.takeScreenshot("glue-3-whole");
			context.getInput().releaseKey(options -> options.keyShift);

			// стапель под прицелом
			boat.run("tp @a 3.5 -56 2.5");
			boat.look(Vec3.atCenterOf(Boat.CRADLE));
			context.waitTicks(15);
			context.takeScreenshot("glue-4-cradle");

			// удар снимает клей, а блок цел
			boat.run("tp @a -2 -57 11.5");
			boat.look(new Vec3(-2, -59.5, 10.5));
			context.waitTicks(5);
			context.takeScreenshot("glue-5-aimed");
			context.getInput().pressKey(options -> options.keyAttack);
			context.waitTicks(5);
			check(boat.areas() == 4, "областей %d: удар не снял клей", boat.areas());
			check(server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(new BlockPos(-2, -59, 10)).is(Blocks.STONE)), "удар клеем сломал блок");

			// на корабле плёнка едет вместе с ним
			boat.run("tp @a -6 -52 13.5 -140 24");
			boat.press();
			context.waitTicks(40);
			Deck deck = new Deck(context, server);
			deck.steer(new Vec3(0, 3, 0), new Vec3(0.2, 0.3, 0.3), 25);
			deck.steer(Vec3.ZERO, Vec3.ZERO, 5);
			context.takeScreenshot("glue-6-aboard");

			// сам стапель и клей в руке
			boat.run("tp @a 2.5 -60 19.2 180 32");
			context.waitTicks(10);
			context.runOnClient(client -> client.options.hideGui = true);
			context.takeScreenshot("glue-7-models");
			context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			context.waitTicks(3);
			context.takeScreenshot("glue-8-hand");
			System.out.println("КЛЕЙ: все шаги пройдены");
		}
	}
}
