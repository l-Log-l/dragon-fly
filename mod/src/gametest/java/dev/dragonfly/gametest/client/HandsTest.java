package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.gametest.mixin.ParticleAccessor;
import dev.dragonfly.gametest.mixin.ParticleEngineAccessor;
import dev.dragonfly.yard.Yard;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Игрок трогает блоки конструкции в полёте мышью и клавишами: видит, открывает, ставит, ломает, бросает. */
public class HandsTest implements FabricClientGameTest {
	private static final Vec3 COURSE = new Vec3(3, 0.3, 2), SPIN = new Vec3(0.1, 0.8, 0);

	private ClientGameTestContext context;
	private TestServerContext server;
	private Deck deck;
	/** Блок мира, который попал в нуль конструкции. */
	private BlockPos anchor;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("hands")) {
			return;
		}
		this.context = context;
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			server = game.getServer();
			deck = new Deck(context, server);
			server.runCommand("gamerule minecraft:advance_time false");
			server.runCommand("time set 6000");
			server.runCommand("weather clear");
			server.runCommand("gamemode survival @a");
			server.runCommand("fill 0 -30 0 8 -30 8 oak_planks");
			server.runCommand("setblock 6 -29 4 chest[facing=west]");
			server.runCommand("setblock 4 -29 6 stone");
			server.runCommand("setblock 2 -29 4 torch");
			server.runCommand("setblock 2 -29 5 torch");
			server.runCommand("setblock 2 -29 3 torch");
			server.runCommand("setblock 0 -29 0 stone");
			server.runCommand("tp @a 4.5 -29 4.5 0 0");
			context.waitTicks(20);
			game.getClientWorld().waitForChunksRender();
			server.runCommand("construct assemble 0 -30 0 8 -28 8");
			context.waitFor(client -> !ClientConstructs.of(client.level).isEmpty());
			deck.steer(Vec3.ZERO, Vec3.ZERO, 20);
			anchor = context.computeOnClient(client -> new BlockPos(0, -30, 0).subtract(BlockPos.containing(Deck.of(client).box().getMinPosition())));
			deck.steer(COURSE, SPIN, 20);

			chest();
			place();
			frame();
			dig();
			sparks();
			toss();
			pass();
		}
	}

	/** Блок двора, который в мире стоял здесь. */
	private BlockPos yard(int x, int y, int z) {
		return context.computeOnClient(client -> Deck.of(client).zero.offset(x - anchor.getX(), y - anchor.getY(), z - anchor.getZ()));
	}

	/** Поворачивает игрока к точке двора; дальше его поворачивает сама палуба. */
	private void aim(Vec3 yard) {
		context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, Deck.of(client).toWorld(yard)));
		deck.steer(COURSE, SPIN);
	}

	private void sees(BlockPos pos) {
		context.runOnClient(client -> {
			HitResult hit = client.hitResult;
			check(hit instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK && block.getBlockPos().equals(pos), "игрок видит %s, а не %s",
					hit instanceof BlockHitResult block ? block.getType() + " " + block.getBlockPos() : hit, pos);
			check(hit.getLocation().distanceTo(client.player.getEyePosition()) < 5, "точка встречи не в мире: %s", hit.getLocation());
		});
	}

	private void same(BlockPos pos, Block block, String what) {
		Block here = context.computeOnClient(client -> client.level.getBlockState(pos).getBlock());
		Block there = server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(pos).getBlock());
		check(here == block && there == block, "%s: у игрока %s, на сервере %s", what, here, there);
	}

	private void chest() {
		BlockPos chest = yard(6, -29, 4);
		aim(Vec3.atCenterOf(chest));
		sees(chest);
		context.takeScreenshot("hands-chest");
		context.getInput().pressKey(options -> options.keyUse);
		deck.steer(COURSE, SPIN, 5);
		check(context.computeOnClient(client -> client.screen instanceof ContainerScreen), "сундук не открылся");
		deck.steer(COURSE, SPIN, 30);
		check(context.computeOnClient(client -> client.screen instanceof ContainerScreen), "сундук захлопнулся в полёте");
		check(server.computeOnServer(minecraft -> player(minecraft).containerMenu instanceof ChestMenu), "на сервере сундук закрыт");
		context.takeScreenshot("hands-open");
		context.runOnClient(client -> client.player.closeContainer());
		deck.steer(COURSE, SPIN, 3);
	}

	private void place() {
		server.runCommand("item replace entity @a weapon.mainhand with cobblestone 5");
		deck.steer(COURSE, SPIN, 3);
		BlockPos under = yard(5, -30, 6);
		aim(Vec3.upFromBottomCenterOf(under, 1));
		sees(under);
		context.getInput().pressKey(options -> options.keyUse);
		deck.steer(COURSE, SPIN, 1);
		check(context.computeOnClient(client -> client.level.getBlockState(under.above()).is(Blocks.COBBLESTONE)), "у игрока блок не появился сразу");
		deck.steer(COURSE, SPIN, 4);
		same(under.above(), Blocks.COBBLESTONE, "поставленный блок");
		int left = server.computeOnServer(minecraft -> player(minecraft).getMainHandItem().getCount());
		check(left == 4, "в руке осталось %d", left);
		context.takeScreenshot("hands-placed");
	}

	/** Рамка вешается на блок летящей палубы, берёт предмет и поворачивает его. */
	private void frame() {
		server.runCommand("item replace entity @a weapon.mainhand with item_frame");
		deck.steer(COURSE, SPIN, 3);
		BlockPos wall = yard(5, -29, 6);
		aim(Vec3.atCenterOf(wall).add(0, 0, -0.5));
		sees(wall);
		context.getInput().pressKey(options -> options.keyUse);
		deck.steer(COURSE, SPIN, 5);
		Vec3 middle = context.computeOnClient(client -> {
			List<ItemFrame> frames = client.level.getEntitiesOfClass(ItemFrame.class, new AABB(wall).inflate(1));
			check(frames.size() == 1, "рамок у игрока %d", frames.size());
			return frames.getFirst().position();
		});
		server.runCommand("item replace entity @a weapon.mainhand with diamond_sword");
		deck.steer(COURSE, SPIN, 3);
		for (int i = 0; i < 2; i++) {
			aim(middle);
			context.runOnClient(client -> {
				check(client.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof ItemFrame, "прицел не на рамке: %s", client.hitResult.getType());
				check(client.hitResult.getLocation().distanceTo(Deck.of(client).toWorld(middle)) < 0.2, "точка прицела не на рамке");
			});
			context.getInput().pressKey(options -> options.keyUse);
			deck.steer(COURSE, SPIN, 5);
		}
		context.runOnClient(client -> {
			ItemFrame frame = client.level.getEntitiesOfClass(ItemFrame.class, new AABB(wall).inflate(1)).getFirst();
			check(frame.getItem().is(Items.DIAMOND_SWORD) && frame.getRotation() == 1, "в рамке %s, поворот %d", frame.getItem(), frame.getRotation());
		});
		context.takeScreenshot("hands-frame");
	}

	private void dig() {
		server.runCommand("item replace entity @a weapon.mainhand with wooden_pickaxe");
		deck.steer(COURSE, SPIN, 3);
		BlockPos stone = yard(4, -29, 6);
		aim(Vec3.atCenterOf(stone));
		sees(stone);
		context.getInput().holdKey(options -> options.keyAttack);
		deck.steer(COURSE, SPIN, 16);
		context.takeScreenshot("hands-cracks");
		int chips = particles(true);
		check(chips > 5, "крошек от камня на палубе: %d", chips);
		same(stone, Blocks.STONE, "недоломанный камень");
		deck.steer(COURSE, SPIN, 14);
		context.getInput().releaseKey(options -> options.keyAttack);
		deck.steer(COURSE, SPIN, 5);
		same(stone, Blocks.AIR, "сломанный камень");
		context.takeScreenshot("hands-broken");
	}

	/** Факелы на палубе горят и дымят, и их дым не остаётся во дворе, когда улетает. */
	private void sparks() {
		deck.steer(COURSE, SPIN, 60);
		int here = particles(true);
		check(here > 0, "у факелов на палубе нет ни дыма, ни огня");
		context.takeScreenshot("hands-torches");
	}

	/** Снежок летит туда, куда игрок смотрел, а не туда, куда палуба с тех пор повернулась. */
	private void toss() {
		server.runCommand("item replace entity @a weapon.mainhand with snowball 3");
		Vec3 fast = new Vec3(0, 3, 0);
		for (int i = 0; i < 10; i++) {
			deck.steer(Vec3.ZERO, fast);
		}
		context.runOnClient(client -> client.player.setXRot(-20));
		deck.steer(Vec3.ZERO, fast);
		context.getInput().pressKey(options -> options.keyUse);
		Vec3 look = context.computeOnClient(client -> client.player.getLookAngle());
		deck.steer(Vec3.ZERO, fast);
		double[] dot = server.computeOnServer(minecraft -> {
			ServerPlayer player = player(minecraft);
			List<Snowball> balls = minecraft.overworld().getEntitiesOfClass(Snowball.class, player.getBoundingBox().inflate(10));
			check(balls.size() == 1, "снежков %d", balls.size());
			Vec3 way = balls.getFirst().getDeltaMovement();
			return new double[]{way.normalize().dot(player.getLookAngle()), way.length()};
		});
		check(dot[0] > 0.97, "снежок летит в сторону: %.3f, взгляд %s", dot[0], look);
	}

	/** Палуба пролетает мимо стоящего на столбе, а он на лету ломает её блок. */
	private void pass() {
		server.runCommand("item replace entity @a weapon.mainhand with diamond_pickaxe");
		server.runCommand("gamemode creative @a");
		deck.steer(Vec3.ZERO, Vec3.ZERO, 3);
		BlockPos stone = yard(0, -29, 0);
		// встаёт рядом с углом палубы, но не на неё
		server.runOnServer(minecraft -> {
			ServerPlayer player = player(minecraft);
			Vec3 at = Deck.of(minecraft.overworld()).toWorld(Vec3.atCenterOf(stone).add(-3, 0, -3));
			BlockPos floor = BlockPos.containing(at.x, at.y - 1, at.z);
			minecraft.overworld().setBlockAndUpdate(floor, Blocks.GLASS.defaultBlockState());
			player.teleportTo(floor.getX() + 0.5, floor.getY() + 1, floor.getZ() + 0.5);
		});
		deck.steer(Vec3.ZERO, Vec3.ZERO, 10);
		Vec3 along = context.computeOnClient(client -> Deck.of(client).toWorld(Vec3.atCenterOf(stone)).subtract(client.player.position()).multiply(1, 0, 1).normalize());
		Vec3 side = new Vec3(-along.z * 5, 0, along.x * 5);
		deck.steer(side.scale(-1), Vec3.ZERO, 8);
		boolean seen = false;
		for (int t = 0; t < 20 && !seen; t++) {
			context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES, Deck.of(client).toWorld(Vec3.atCenterOf(stone))));
			deck.steer(side, Vec3.ZERO);
			seen = context.computeOnClient(client -> client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(stone));
		}
		check(seen, "мимо пролетает, а не видно");
		context.takeScreenshot("hands-passing");
		context.getInput().pressKey(options -> options.keyAttack);
		deck.steer(side, Vec3.ZERO, 4);
		same(stone, Blocks.AIR, "камень на пролетающей палубе");
	}

	/** Сколько частиц живёт во дворе (или в мире рядом с палубой). */
	private int particles(boolean inYard) {
		return context.computeOnClient(client -> {
			ClientConstruct construct = Deck.of(client);
			int count = 0;
			for (ParticleGroup<?> group : ((ParticleEngineAccessor) client.particleEngine).dragonfly$particles().values()) {
				for (Particle particle : group.getAll()) {
					ParticleAccessor at = (ParticleAccessor) particle;
					if (Yard.contains(at.dragonfly$x())) {
						Vec3 local = new Vec3(at.dragonfly$x(), at.dragonfly$y(), at.dragonfly$z()).subtract(Vec3.atLowerCornerOf(construct.zero));
						check(construct.box().inflate(3).contains(local), "частица потерялась во дворе: %s", local);
					}
					count += Yard.contains(at.dragonfly$x()) == inYard ? 1 : 0;
				}
			}
			return count;
		});
	}

	private static ServerPlayer player(net.minecraft.server.MinecraftServer minecraft) {
		return minecraft.getPlayerList().getPlayers().getFirst();
	}
}
