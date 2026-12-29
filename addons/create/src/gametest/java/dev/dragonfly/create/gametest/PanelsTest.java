package dev.dragonfly.create.gametest;

import com.mojang.blaze3d.platform.Window;
import com.zurrtum.create.client.content.equipment.goggles.GoggleOverlayRenderer;
import com.zurrtum.create.client.content.redstone.link.RedstoneLinkFrequencySlot;
import com.zurrtum.create.client.foundation.blockEntity.ValueSettingsScreen;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.ValueSettingsBehaviour;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;
import com.zurrtum.create.client.foundation.blockEntity.behaviour.scrollValue.ScrollValueBehaviour;
import com.zurrtum.create.api.behaviour.BlockEntityBehaviour;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.zurrtum.create.content.redstone.link.ServerLinkBehaviour;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import com.zurrtum.create.foundation.blockEntity.behaviour.BehaviourType;
import com.zurrtum.create.foundation.blockEntity.behaviour.filtering.ServerFilteringBehaviour;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.create.mixin.world.MechanicalBearingAccessor;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * Окошки на самих блоках Create: частота связи, фильтр, число мотора и подсказка очков. Нажимают их настоящей кнопкой мыши, одинаково в мире и на
 * летящем накренённом корабле, а спрашивают потом у сервера. И лопасти на подшипнике: их видно там, где они есть.
 */
public class PanelsTest implements FabricClientGameTest {
	private static final BlockPos YARD = new BlockPos(0, -54, 0);
	private static final BlockPos LINK = YARD.offset(1, 1, 3), CRATE = YARD.offset(3, 1, 3), MOTOR = YARD.offset(5, 1, 3), BEARING = YARD.offset(3, 2, 0),
			SEAT = YARD.offset(3, 1, 5), LEVER = YARD.offset(4, 1, 4), CAB = YARD.offset(3, 1, 4);
	/** Что выставить мотору. */
	private static final int SPEED = 64;

	@Override
	public void runTest(ClientGameTestContext context) {
		context.runOnClient(client -> {
			client.options.cloudStatus().set(CloudStatus.OFF);
			// без интерфейса игры нет и подсказки очков
			client.options.hideGui = false;
		});
		try (TestSingleplayerContext game = context.worldBuilder().create()) {
			new Panels(context, game).run();
		}
		if (!WRONG.isEmpty()) {
			throw new AssertionError(String.join("; ", WRONG));
		}
	}

	private static final List<String> WRONG = new CopyOnWriteArrayList<>();

	/** Неудачи копятся: одна сцена стоит минуту, и лучше узнать обо всех разом. */
	private static void check(boolean right, String problem, Object... values) {
		if (!right) {
			WRONG.add(String.format(Locale.ROOT, problem, values));
			System.out.println("ОКОШКИ: " + WRONG.getLast());
		}
	}

	private static final class Panels {
		private final ClientGameTestContext context;
		private final TestServerContext server;
		private final TestSingleplayerContext game;
		private String where = "world";

		private Panels(ClientGameTestContext context, TestSingleplayerContext game) {
			this.context = context;
			this.game = game;
			server = game.getServer();
		}

		private void run() {
			for (String command : List.of("gamerule minecraft:advance_time false", "gamerule minecraft:spawn_mobs false", "gamerule minecraft:command_block_output false", "time set 3000",
					"weather clear", "gamemode creative @a", "item replace entity @a armor.head with create:goggles")) {
				server.runCommand(command);
			}
			build();
			game.getClientWorld().waitForChunksRender();
			stand();
			panels("diamond", "redstone");

			server.runOnServer(minecraft -> {
				try {
					Construct ship = Construct.launch(minecraft.overworld(), YARD);
					ship.body().setGravity(0);
				} catch (AssemblyException refused) {
					throw new AssertionError(refused.reason().getString());
				}
			});
			context.waitFor(client -> !Construct.all(client.level).isEmpty());
			context.waitTicks(10);
			server.runOnServer(minecraft -> {
				Construct ship = Construct.all(minecraft.overworld()).getFirst();
				HOME = ship.toYard(YARD).subtract(YARD);
				((CreativeMotorBlockEntity) minecraft.overworld().getBlockEntity(ship.toYard(MOTOR))).generatedSpeed.setValue(16);
				ship.body().setVelocity(new Vec3(1.5, 0.4, -1));
				ship.body().setSpin(new Vec3(1.5, 6, 1));
			});
			where = "ship";
			context.waitTicks(40);
			panels("emerald", "gold_ingot");
			seated();
		}

		/** Сидя достают до рычага и до пульта, корабль слушается клавиш, со стороны всё это видно, а присел — встал. */
		private void seated() {
			hold("air");
			aim(SEAT, state -> new Vec3(0.5, 0.45, 0.5));
			use(1);
			check(context.computeOnClient(client -> client.player.isPassenger()), "не сел");
			context.waitTicks(20);
			check(context.computeOnClient(client -> client.player.isPassenger()), "сиденье сбросило");
			aim(LEVER, state -> new Vec3(0.5, 0.2, 0.5));
			use(1);
			check(server.computeOnServer(minecraft -> minecraft.overworld().getBlockState(now(minecraft.overworld(), LEVER)).getValue(BlockStateProperties.POWERED)), "до рычага с сиденья не дотянулся");
			for (CameraType side : new CameraType[] {CameraType.THIRD_PERSON_BACK, CameraType.THIRD_PERSON_FRONT}) {
				context.runOnClient(client -> client.options.setCameraType(side));
				context.waitTicks(5);
				shot("seated-" + side.name().toLowerCase(Locale.ROOT));
			}
			context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));

			aim(CAB, state -> new Vec3(0.5, 0.6, 0.5));
			shot("cab");
			use(1);
			double[] pull = new double[2];
			for (int i = 0; i < 2; i++) {
				boolean up = i == 0;
				context.getInput().holdKey(options -> up ? options.keyJump : options.keySprint);
				context.waitTicks(20);
				pull[i] = server.computeOnServer(minecraft -> Devices.force(minecraft.overworld(), now(minecraft.overworld(), BEARING), 0));
				context.getInput().releaseKey(options -> up ? options.keyJump : options.keySprint);
				context.waitTicks(4);
			}
			check(pull[0] > pull[1] + 10, "пульт не правит лопастями: вверх %.0f Н, вниз %.0f Н", pull[0], pull[1]);
			check(context.computeOnClient(client -> client.player.isPassenger()), "за пультом слетел с сиденья");
			context.getInput().holdKeyFor(options -> options.keyShift, 3);
			context.waitTicks(10);
			check(!context.computeOnClient(client -> client.player.isPassenger()), "не встать");
			double off = context.computeOnClient(client -> client.player.position().distanceTo(Construct.toWorld(client.level, Vec3.atCenterOf(now(client.level, SEAT)))));
			check(off < 3, "встал в %.1f от сиденья", off);
			shot("stood");
		}

		private void build() {
			server.runCommand("fill 0 -54 0 6 -54 6 oak_planks");
			put(LINK, "create:redstone_link[facing=up]");
			put(CRATE, "create:creative_crate");
			put(MOTOR, "create:creative_motor[facing=up]");
			put(BEARING.below(), "create:creative_motor[facing=up]");
			// винт на корабле один и сбоку: чтобы штурвал правил им, а не выравнивал им палубу, её держит маховик
			put(YARD.offset(6, 1, 0), "create:creative_motor[facing=up]");
			put(YARD.offset(6, 2, 0), "create:flywheel[axis=y]");
			put(BEARING, "create:mechanical_bearing[facing=up]");
			put(BEARING.above(), "oak_log");
			for (Direction side : Direction.Plane.HORIZONTAL) {
				put(BEARING.above().relative(side), "create:white_sail[facing=up]");
			}
			put(SEAT, "create:red_seat");
			put(LEVER, "lever[face=floor,facing=north]");
			put(CAB, "create:controls[facing=south]");
			context.waitTicks(10);
		}

		private void put(BlockPos pos, String block) {
			server.runCommand("setblock %d %d %d %s".formatted(pos.getX(), pos.getY(), pos.getZ(), block));
		}

		private void stand() {
			server.runCommand("tp @a 3.5 -53 5.6 180 30");
			context.waitTicks(10);
		}

		private void hold(String item) {
			server.runCommand("item replace entity @a weapon.mainhand with " + item);
			context.waitTicks(4);
		}

		private void panels(String filter, String frequency) {
			// связь: обе ячейки
			hold(frequency);
			for (boolean first : new boolean[] {true, false}) {
				aim(LINK, state -> new RedstoneLinkFrequencySlot(first).getLocalOffset(state));
				if (first) {
					shot("link");
				}
				use(1);
				String now = ask(LINK, blocks -> {
					ServerLinkBehaviour link = blocks.getBehaviour(ServerLinkBehaviour.TYPE);
					return name((first ? link.frequencyFirst : link.frequencyLast).getStack());
				});
				check(now.equals(frequency), "%s: ячейка связи %s — %s, а клали %s", where, first, now, frequency);
			}

			// фильтр
			hold(filter);
			aim(CRATE, state -> slot(CRATE, FilteringBehaviour.TYPE));
			shot("filter");
			use(1);
			String chosen = ask(CRATE, blocks -> name(blocks.getBehaviour(ServerFilteringBehaviour.TYPE).getFilter()));
			check(chosen.equals(filter), "%s: в фильтре %s, а клали %s", where, chosen, filter);

			// число: держим кнопку, открывается доска, отпускаем её на другом числе
			hold("air");
			aim(MOTOR, state -> slot(MOTOR, ScrollValueBehaviour.TYPE));
			shot("number");
			context.getInput().holdKey(options -> options.keyUse);
			for (int i = 0; i < 12; i++) {
				look(MOTOR, slot(MOTOR, ScrollValueBehaviour.TYPE));
				context.waitTick();
			}
			check(context.computeOnClient(client -> client.screen instanceof ValueSettingsScreen), "%s: доска чисел не открылась", where);
			context.waitTicks(30);
			check(context.computeOnClient(client -> client.screen instanceof ValueSettingsScreen), "%s: доска чисел закрылась сама", where);
			Vec2 at = context.computeOnClient(client -> {
				if (!(client.screen instanceof ValueSettingsScreen)) {
					return Vec2.ZERO;
				}
				Window window = client.getWindow();
				Vec2 there = ((ValueSettingsScreen) client.screen).getCoordinateOfValue(0, SPEED);
				return new Vec2((float) (there.x * window.getScreenWidth() / window.getGuiScaledWidth()), (float) (there.y * window.getScreenHeight() / window.getGuiScaledHeight()));
			});
			context.getInput().setCursorPos(at.x, at.y);
			context.waitTicks(2);
			shot("board");
			context.getInput().releaseKey(options -> options.keyUse);
			context.waitTicks(6);
			int speed = ask(MOTOR, blocks -> Math.abs(((CreativeMotorBlockEntity) blocks).generatedSpeed.getValue()));
			check(speed == SPEED, "%s: у мотора %d, а выбрали %d", where, speed, SPEED);

			// подсказка очков
			// сверху окошка нет, а рядом с ним Create подсказку не показывает
			aim(MOTOR, state -> new Vec3(0.5, 0.7, 0.5));
			context.waitTicks(20);
			check(context.computeOnClient(client -> GoggleOverlayRenderer.hoverTicks > 0 && now(client.level, MOTOR).equals(GoggleOverlayRenderer.lastHovered)), "%s: очки о моторе молчат", where);
			shot("goggles");

			// лопасти
			if (where.equals("world")) {
				server.runOnServer(minecraft -> ((MechanicalBearingAccessor) minecraft.overworld().getBlockEntity(BEARING)).dragonfly$assemble(true));
				context.waitTicks(20);
			}
			look(BEARING, new Vec3(0.12, 0.15, 1));
			context.waitTicks(12);
			shot("thrust");
			look(BEARING.above(), new Vec3(0.5, 0.5, 0.5));
			context.waitTicks(10);
			shot("sails");
			int turning = context.computeOnClient(client -> {
				BlockPos bearing = now(client.level, BEARING);
				return client.level.getEntitiesOfClass(AbstractContraptionEntity.class, new AABB(bearing).inflate(3), any -> true).size();
			});
			check(turning == 1, "%s: лопастей на подшипнике у игрока %d", where, turning);
		}

		private static String name(ItemStack stack) {
			return stack.is(Items.AIR) ? "ничего" : BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		}

		/** Где у блока окошко, от угла его клетки. */
		private <T extends BlockEntityBehaviour<?>> Vec3 slot(BlockPos pos, BehaviourType<T> type) {
			return context.computeOnClient(client -> {
				SmartBlockEntity blocks = (SmartBlockEntity) client.level.getBlockEntity(now(client.level, pos));
				ValueBoxTransform slot = ((ValueSettingsBehaviour) blocks.getBehaviour(type)).getSlotPositioning();
				if (slot instanceof ValueBoxTransform.Sided sided) {
					sided.fromSide(Direction.SOUTH);
				}
				return slot.getLocalOffset(blocks.getBlockState());
			});
		}

		private void aim(BlockPos pos, Function<BlockState, Vec3> slot) {
			Vec3 spot = slot.apply(context.computeOnClient(client -> client.level.getBlockState(now(client.level, pos))));
			for (int i = 0; i < 6; i++) {
				look(pos, spot);
				context.waitTick();
			}
			context.runOnClient(client -> check(client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(now(client.level, pos)),
					"%s: игрок смотрит на %s, а не на %s", where, client.hitResult instanceof BlockHitResult hit ? hit.getBlockPos() + " " + client.level.getBlockState(hit.getBlockPos()) : client.hitResult,
					now(client.level, pos)));
		}

		private void look(BlockPos pos, Vec3 spot) {
			context.runOnClient(client -> client.player.lookAt(EntityAnchorArgument.Anchor.EYES,
					Construct.toWorld(client.level, Vec3.atLowerCornerOf(now(client.level, pos)).add(spot))));
		}

		private void use(int ticks) {
			context.getInput().holdKeyFor(options -> options.keyUse, ticks);
			context.waitTicks(6);
		}

		private <T> T ask(BlockPos pos, Function<SmartBlockEntity, T> what) {
			return server.computeOnServer(minecraft -> {
				ServerLevel level = minecraft.overworld();
				return what.apply((SmartBlockEntity) level.getBlockEntity(now(level, pos)));
			});
		}

		private static BlockPos now(Level level, BlockPos cell) {
			List<Construct> ships = Construct.all(level);
			return ships.isEmpty() ? cell : HOME == null ? ships.getFirst().toYard(cell) : cell.offset(HOME);
		}

		private void shot(String name) {
			context.takeScreenshot("panels-" + where + "-" + name);
		}
	}

	/** Насколько клетки мастерской во дворе сдвинуты от прежних: корабль улетит, а сдвиг останется. */
	private static volatile BlockPos HOME;
}
