package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.client.ClientConstructEvents;
import dev.dragonfly.api.client.Scene;
import dev.dragonfly.construct.ServerConstructs;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Рисование модов на корабле. Рисует здесь «чужой мод»: ему видно только то, что открыто всем. */
public class DrawClientTest implements FabricClientGameTest {
	private static final int GROUND = -60;
	/** Где у корабля двигатели: их ищут, когда он появился. */
	private static final Map<Construct, List<BlockPos>> ENGINES = new HashMap<>();
	private static int pictures, shadows;
	/** Насколько нарисованное разошлось с местом, где оно должно быть. */
	private static double off;
	private static boolean behind;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("draw")) {
			return;
		}
		ClientConstructEvents.APPEARED.register(ship -> ship.forEachBlock((pos, state) -> {
			if (state.is(Blocks.GOLD_BLOCK)) {
				ENGINES.computeIfAbsent(ship, one -> new ArrayList<>()).add(pos.immutable());
			}
		}));
		ClientConstructEvents.GONE.register(ENGINES::remove);
		ClientConstructEvents.DRAW.register(DrawClientTest::sloppy);
		ClientConstructEvents.DRAW.register(DrawClientTest::draw);

		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			TestServerContext server = game.getServer();
			Deck deck = new Deck(context, server);
			for (String command : List.of("gamerule minecraft:advance_time false", "gamerule minecraft:random_tick_speed 0", "time set 3000", "weather clear", "gamemode spectator @a",
					"fill -2 -54 -4 2 -54 4 oak_planks", "fill -2 -53 -4 -2 -53 4 oak_fence", "fill 2 -53 -4 2 -53 4 oak_fence", "setblock 0 -53 0 gold_block", "setblock 0 -53 3 redstone_block",
					"tp @a 7.5 -52 -5.5 54 10")) {
				server.runCommand(command);
			}
			context.runOnClient(client -> client.options.hideGui = true);
			context.waitTicks(10);
			Drawn.await(context);
			deck.launch(0, -54, 0);
			context.waitFor(client -> !ENGINES.isEmpty());
			context.waitTicks(10);
			context.takeScreenshot("draw-0-level");
			deck.steer(Vec3.ZERO, new Vec3(0, 1.5, 0), 12);
			deck.steer(Vec3.ZERO, new Vec3(2, 0, 0), 12);
			pictures = shadows = 0;
			deck.steer(new Vec3(-2, 1, 0), new Vec3(0, 1, 1), 10);
			context.takeScreenshot("draw-1-flying");
			deck.steer(Vec3.ZERO, Vec3.ZERO, 6);
			context.takeScreenshot("draw-2-rolled");
			System.out.printf("РИСОВАНИЕ: картинок %d, проходов теней %d, от своего места до %.6f блока%n", pictures, shadows, off);
			check(pictures > 0 && off < 1e-3, "нарисованное отстало от корабля на %.4f", off);
			check(shadows == 0 || shadows == pictures, "картинок %d, а теней %d", pictures, shadows);
			check(!behind, "видно и то, что за спиной");

			// исчез корабль — исчезло и нарисованное
			server.runOnServer(minecraft -> ServerConstructs.of(minecraft.overworld()).all().iterator().next().remove());
			context.waitFor(client -> Construct.all(client.level).isEmpty());
			check(ENGINES.isEmpty(), "о том, что корабля нет, не сказано");
			context.waitTicks(3);
			context.takeScreenshot("draw-3-gone");
		}
	}

	/** Этот мод забывает всё вернуть на место. Следующему это мешать не должно. */
	private static void sloppy(Scene scene) {
		scene.poses().pushPose();
		scene.poses().translate(5, 5, 5);
		scene.poses().scale(2, 2, 2);
		ENGINES.values().forEach(all -> scene.at(all.getFirst(), here -> {
			here.poses().pushPose();
			here.poses().translate(1, 2, 3);
		}));
	}

	private static void draw(Scene scene) {
		if (scene.shadow()) {
			shadows++;
		} else {
			pictures++;
			Vec3 back = new Vec3(scene.camera().orientation.transform(new Vector3f(0, 0, 1))).scale(20);
			behind |= scene.sees(AABB.ofSize(scene.camera().pos.add(back), 1, 1, 1));
		}
		float time = scene.level().getGameTime() + scene.partialTick();
		ENGINES.forEach((ship, engines) -> {
			for (BlockPos engine : engines) {
				if (!scene.sees(ship.bounds().inflate(8))) {
					continue;
				}
				verify(scene, ship, engine);
				// такой же блок, как настоящий рядом
				scene.at(engine.north(3), here -> block(here, engine.north(3), Blocks.REDSTONE_BLOCK));
				// винт во много раз больше своего блока
				scene.at(engine.above(), here -> {
					PoseStack poses = here.poses();
					poses.translate(0.5, 0.2, 0.5);
					poses.mulPose(Axis.YP.rotationDegrees(time * 25));
					for (int blade = 0; blade < 3; blade++) {
						poses.pushPose();
						poses.mulPose(Axis.YP.rotationDegrees(120 * blade));
						poses.scale(3.5f, 0.12f, 0.5f);
						poses.translate(0, 0, -0.5);
						block(here, engine.above(), Blocks.STRIPPED_BIRCH_LOG);
						poses.popPose();
					}
				});
				if (scene.shadow()) {
					continue;
				}
				// надпись смотрит на игрока, как бы ни лежал корабль
				scene.at(Vec3.atCenterOf(engine).add(0, 1.5, 0), here -> here.nodes().submitNameTag(here.poses(), Vec3.ZERO, 0, Component.literal("Винт"), true,
						LightTexture.FULL_BRIGHT, 1, here.camera()));
				// луч — в осях мира, от днища к земле
				Vec3 from = ship.toWorld(Vec3.atCenterOf(engine).add(0, -1.5, 0)), way = new Vec3(0, GROUND - from.y, 0);
				Vec3 side = way.cross(from.subtract(scene.camera().pos)).normalize().scale(0.15);
				scene.at(from, here -> here.nodes().submitCustomGeometry(here.poses(), RenderTypes.lightning(), (pose, to) -> {
					corner(to, pose, side);
					corner(to, pose, side.reverse());
					corner(to, pose, way.subtract(side));
					corner(to, pose, way.add(side));
				}));
			}
		});
	}

	private static void block(Scene here, BlockPos pos, Block block) {
		here.nodes().submitBlock(here.poses(), block.defaultBlockState(), LevelRenderer.getLightColor(here.level(), pos), OverlayTexture.NO_OVERLAY, 0);
	}

	private static void corner(VertexConsumer to, PoseStack.Pose pose, Vec3 at) {
		to.addVertex(pose, (float) at.x, (float) at.y, (float) at.z).setColor(0.3f, 0.9f, 1f, 0.6f);
	}

	/** Там ли рисует сцена, где корабль, и откуда ли на него смотрит. */
	private static void verify(Scene scene, Construct ship, BlockPos engine) {
		Vec3 eye = scene.camera().pos, there = ship.toWorld(engine);
		scene.at(engine, here -> {
			if (!scene.shadow()) {
				Vector3f drawn = here.poses().last().pose().transformPosition(new Vector3f(0.5f, 0.5f, 0.5f));
				off = Math.max(off, new Vec3(drawn).distanceTo(there.subtract(eye)));
			}
			off = Math.max(off, ship.toWorld(here.camera().pos).distanceTo(eye));
			Quaternionf look = new Quaternionf(ship.turn()).mul(here.camera().orientation);
			off = Math.max(off, 1 - Math.abs(look.dot(scene.camera().orientation)));
		});
	}
}
