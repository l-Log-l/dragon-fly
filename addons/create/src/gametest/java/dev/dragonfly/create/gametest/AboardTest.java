package dev.dragonfly.create.gametest;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.contraptions.actors.seat.SeatBlock;
import com.zurrtum.create.content.contraptions.actors.seat.SeatEntity;
import com.zurrtum.create.content.contraptions.bearing.BearingBlock;
import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.zurrtum.create.content.contraptions.bearing.SailBlock;
import com.zurrtum.create.content.contraptions.glue.SuperGlueEntity;
import com.zurrtum.create.content.contraptions.piston.LinearActuatorBlockEntity;
import com.zurrtum.create.content.contraptions.piston.MechanicalPistonBlock;
import com.zurrtum.create.content.contraptions.piston.PistonExtensionPoleBlock;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import com.zurrtum.create.content.kinetics.base.DirectionalAxisKineticBlock;
import com.zurrtum.create.content.kinetics.belt.BeltBlockEntity;
import com.zurrtum.create.content.kinetics.belt.item.BeltConnectorItem;
import com.zurrtum.create.content.kinetics.deployer.DeployerBlock;
import com.zurrtum.create.content.kinetics.deployer.DeployerBlockEntity;
import com.zurrtum.create.content.kinetics.drill.DrillBlock;
import com.zurrtum.create.content.kinetics.motor.CreativeMotorBlock;
import com.zurrtum.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.zurrtum.create.content.kinetics.simpleRelays.ShaftBlock;
import com.zurrtum.create.content.logistics.box.PackageEntity;
import com.zurrtum.create.content.logistics.box.PackageItem;
import com.zurrtum.create.infrastructure.fluids.FluidStack;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.create.mixin.world.MechanicalBearingAccessor;
import java.util.List;
import java.util.Locale;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Механика Create на корабле: сидеть, крутить, поднимать и возить. Почти каждая проверка — жалоба игроков на соседний мод, см. docs/research.md. */
public class AboardTest {
	/** Корабль, который ещё не спустили: ставим блоки в мире, потом зовём {@link #launch}. */
	private static final class Slip {
		final GameTestHelper test;
		final ServerLevel level;
		Construct ship;

		Slip(GameTestHelper test) {
			this.test = test;
			level = test.getLevel();
			for (BlockPos pos : BlockPos.betweenClosed(at(1, 1, 1), at(7, 1, 7))) {
				level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState());
			}
		}

		BlockPos at(int x, int y, int z) {
			return test.absolutePos(new BlockPos(x, y, z));
		}

		void put(int x, int y, int z, BlockState state) {
			level.setBlockAndUpdate(at(x, y, z), state);
		}

		void glue(int x1, int y1, int z1, int x2, int y2, int z2) {
			level.addFreshEntity(new SuperGlueEntity(level, SuperGlueEntity.span(at(x1, y1, z1), at(x2, y2, z2))));
		}

		void motor(int x, int y, int z, Direction side, int speed) {
			put(x, y, z, AllBlocks.CREATIVE_MOTOR.defaultBlockState().setValue(CreativeMotorBlock.FACING, side));
			if (speed != 0) {
				speed(at(x, y, z), speed);
			}
		}

		void speed(BlockPos motor, int speed) {
			((CreativeMotorBlockEntity) level.getBlockEntity(motor)).generatedSpeed.setValue(speed);
		}

		/** Спускает и сразу пускает лететь накренённым. */
		void launch(boolean flies) {
			try {
				ship = Construct.launch(level, at(1, 1, 1));
			} catch (AssemblyException refused) {
				throw test.assertionException(refused.reason());
			}
			ship.body().setGravity(0);
			if (flies) {
				ship.body().setVelocity(new Vec3(3, 0.5, -2));
				ship.body().setSpin(new Vec3(3, 25, 2));
			}
		}

		BlockPos yard(int x, int y, int z) {
			return ship.toYard(at(x, y, z));
		}

		List<AbstractContraptionEntity> moving() {
			return level.getEntitiesOfClass(AbstractContraptionEntity.class, ship.yard().inflate(8), any -> true);
		}

		void check(boolean good, String what, Object... parts) {
			test.assertTrue(good, Component.literal(String.format(Locale.ROOT, what, parts)));
		}

		void done() {
			if (ship.exists()) {
				ship.remove();
			}
			test.succeed();
		}
	}

	/** Свинья сидит на сиденье: корабль летит и вертится, а она с места не сходит. Сиденье сломали — встала на палубу. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_seat_holds_its_rider(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.put(3, 2, 3, AllBlocks.RED_SEAT.defaultBlockState());
		slip.launch(false);
		BlockPos seat = slip.yard(3, 2, 3);
		Pig pig = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(3, 3, 3));
		SeatBlock.sitDown(slip.level, seat, pig);
		test.runAtTickTime(2, () -> {
			slip.check(pig.getVehicle() instanceof SeatEntity, "не усидела и тика: %s", pig.getVehicle());
			slip.check(SeatBlock.isSeatOccupied(slip.level, seat), "сиденье думает, что свободно");
			slip.ship.body().setVelocity(new Vec3(4, 1, -3));
			slip.ship.body().setSpin(new Vec3(10, 60, 5));
		});
		for (int tick = 4; tick <= 100; tick++) {
			int now = tick;
			test.runAtTickTime(tick, () -> {
				slip.check(pig.getVehicle() instanceof SeatEntity, "на тике %d свалилась", now);
				Vec3 place = slip.ship.toWorld(Vec3.atBottomCenterOf(seat));
				double seated = Construct.toWorld(slip.level, pig.getVehicle().position()).distanceTo(place), off = pig.position().distanceTo(place);
				slip.check(seated < 0.01, "на тике %d сиденье в %.4f от своего блока", now, seated);
				slip.check(off < 1, "на тике %d свинья в %.3f от сиденья", now, off);
			});
		}
		test.runAtTickTime(101, () -> slip.level.destroyBlock(seat, false));
		test.runAtTickTime(104, () -> {
			slip.check(!pig.isPassenger(), "сиденья нет, а она сидит");
			double off = pig.position().distanceTo(slip.ship.toWorld(Vec3.atBottomCenterOf(seat)));
			slip.check(off < 2, "слезла в %.2f от сиденья", off);
			pig.discard();
			slip.done();
		});
	}

	/** Паруса на подшипнике крутятся на летящем корабле и тянут его, корабль с ними весит столько же, а не стало корабля — не стало и их. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_bearing_turns_sails_aboard(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.motor(4, 2, 4, Direction.UP, 64);
		slip.put(4, 3, 4, AllBlocks.MECHANICAL_BEARING.defaultBlockState().setValue(BearingBlock.FACING, Direction.UP));
		slip.put(4, 4, 4, Blocks.OAK_PLANKS.defaultBlockState());
		for (Direction side : Direction.Plane.HORIZONTAL) {
			slip.put(4 + side.getStepX(), 4, 4 + side.getStepZ(), AllBlocks.SAIL.defaultBlockState().setValue(SailBlock.FACING, Direction.UP));
		}
		slip.glue(3, 4, 3, 5, 4, 5);
		slip.launch(true);
		BlockPos bearing = slip.yard(4, 3, 4);
		double[] was = new double[2];
		test.runAtTickTime(5, () -> {
			was[0] = slip.ship.body().mass();
			((MechanicalBearingAccessor) slip.level.getBlockEntity(bearing)).dragonfly$assemble(true);
		});
		test.runAtTickTime(20, () -> {
			slip.check(slip.moving().size() == 1, "построек %d", slip.moving().size());
			slip.check(slip.level.getBlockState(bearing.above()).isAir(), "лопасти остались и блоками");
			was[1] = slip.level.getBlockEntity(bearing) instanceof MechanicalBearingBlockEntity one ? one.getInterpolatedAngle(1) : Double.NaN;
			double mass = slip.ship.body().mass();
			slip.check(Math.abs(mass - was[0]) < was[0] * 1e-3, "корабль весил %.0f кг, а с лопастями на подшипнике %.0f", was[0], mass);
		});
		test.runAtTickTime(60, () -> {
			double angle = ((MechanicalBearingBlockEntity) slip.level.getBlockEntity(bearing)).getInterpolatedAngle(1);
			slip.check(Math.abs(angle - was[1]) > 5, "не крутится: %.1f и %.1f", was[1], angle);
			slip.check(Math.abs(Devices.force(slip.level, bearing, 0)) > 100, "не тянет: %.1f Н", Devices.force(slip.level, bearing, 0));
			AABB there = slip.ship.yard().inflate(8);
			slip.ship.remove();
			test.runAfterDelay(3, () -> {
				slip.check(slip.level.getEntitiesOfClass(AbstractContraptionEntity.class, there, any -> true).isEmpty(), "корабля нет, а лопасти висят");
				test.succeed();
			});
		});
	}

	/** Корабль сел с крутящимися лопастями: блоков столько же, и на земле они крутятся снова. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void a_ship_lands_with_a_turning_bearing(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.motor(4, 2, 4, Direction.UP, 32);
		slip.put(4, 3, 4, AllBlocks.MECHANICAL_BEARING.defaultBlockState().setValue(BearingBlock.FACING, Direction.UP));
		slip.put(4, 4, 4, Blocks.OAK_PLANKS.defaultBlockState());
		slip.launch(false);
		((MechanicalBearingAccessor) slip.level.getBlockEntity(slip.yard(4, 3, 4))).dragonfly$assemble(true);
		boolean[] asked = {false};
		test.runAtTickTime(20, () -> {
			slip.check(slip.moving().size() == 1, "построек %d", slip.moving().size());
			try {
				slip.ship.land();
				asked[0] = true;
			} catch (AssemblyException refused) {
				throw test.assertionException(refused.reason());
			}
		});
		test.succeedWhen(() -> {
			slip.check(asked[0] && !slip.ship.exists(), "ещё не сел");
			slip.check(slip.level.getBlockEntity(slip.at(4, 3, 4)) instanceof MechanicalBearingBlockEntity one && one.isRunning(), "подшипник на земле не завёлся");
			int near = slip.level.getEntitiesOfClass(AbstractContraptionEntity.class, new AABB(slip.at(4, 4, 4)).inflate(2), any -> true).size();
			slip.check(near == 1, "построек на земле %d", near);
		});
	}

	/** Поршень поднимает площадку на летящем накренённом корабле, и стоящий на ней едет с ней, а не улетает в небо. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_piston_lifts_its_passenger(GameTestHelper test) {
		Slip slip = new Slip(test);
		for (int y = 2; y <= 4; y++) {
			slip.put(4, y, 4, AllBlocks.PISTON_EXTENSION_POLE.defaultBlockState().setValue(PistonExtensionPoleBlock.FACING, Direction.UP));
			slip.put(3, y, 4, Blocks.OAK_PLANKS.defaultBlockState());
		}
		slip.put(4, 5, 4, AllBlocks.MECHANICAL_PISTON.defaultBlockState().setValue(MechanicalPistonBlock.FACING, Direction.UP)
				.setValue(DirectionalAxisKineticBlock.AXIS_ALONG_FIRST_COORDINATE, true));
		slip.motor(3, 5, 4, Direction.EAST, 0);
		for (int x = 3; x <= 5; x++) {
			for (int z = 3; z <= 5; z++) {
				slip.put(x, 6, z, Blocks.OAK_PLANKS.defaultBlockState());
			}
		}
		slip.glue(3, 6, 3, 5, 6, 5);
		slip.launch(true);
		BlockPos piston = slip.yard(4, 5, 4), motor = slip.yard(3, 5, 4);
		Pig pig = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(4, 7, 4));
		pig.setPos(slip.ship.toWorld(Vec3.atBottomCenterOf(piston.above(2))));
		Pig other = test.spawnWithNoFreeWill(EntityType.PIG, new BlockPos(6, 2, 4));
		BlockPos deck = slip.yard(6, 2, 4);
		other.setPos(slip.ship.toWorld(Vec3.atBottomCenterOf(deck)));
		int[] sign = {48};
		test.runAtTickTime(10, () -> slip.speed(motor, sign[0]));
		test.runAtTickTime(20, () -> {
			if (slip.level.getBlockEntity(piston) instanceof LinearActuatorBlockEntity one && !one.running) {
				slip.speed(motor, -sign[0]);
			}
		});
		double[] most = {0};
		for (int tick = 21; tick <= 120; tick++) {
			int now = tick;
			test.runAtTickTime(tick, () -> {
				LinearActuatorBlockEntity one = (LinearActuatorBlockEntity) slip.level.getBlockEntity(piston);
				most[0] = Math.max(most[0], one.offset);
				Vec3 at = slip.ship.toYard(pig.position()).subtract(Vec3.atLowerCornerOf(piston));
				double feet = one.running ? 2 + one.offset : at.y;
				slip.check(Math.abs(at.y - feet) < 0.35 && Math.abs(at.x - 0.5) < 1 && Math.abs(at.z - 0.5) < 1, "на тике %d площадка на %.2f, а свинья на %s", now, one.offset, at);
			});
		}
		test.runAtTickTime(121, () -> {
			slip.check(most[0] > 2, "площадка поднялась всего на %.2f", most[0]);
			// корабль уже накренён градусов на сорок: сползает стоящий на лифте не больше, чем стоящий на палубе
			double lift = slip.ship.toYard(pig.position()).x - piston.getX(), stays = slip.ship.toYard(other.position()).x - deck.getX();
			slip.check(Math.abs(lift - stays) < 0.15, "на лифте свинья на %.2f, а на палубе на %.2f", lift, stays);
			pig.discard();
			other.discard();
			slip.done();
		});
	}

	/** Вещь и посылка, упавшие на ленту летящего корабля, доезжают до её конца и не пропадают. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void a_belt_carries_and_loses_nothing(GameTestHelper test) {
		Slip slip = new Slip(test);
		BlockState shaft = AllBlocks.SHAFT.defaultBlockState().setValue(ShaftBlock.AXIS, Direction.Axis.X);
		slip.put(4, 2, 2, shaft);
		slip.put(4, 2, 6, shaft);
		BeltConnectorItem.createBelts(slip.level, slip.at(4, 2, 2), slip.at(4, 2, 6));
		slip.motor(3, 2, 2, Direction.EAST, 64);
		slip.launch(false);
		BlockPos middle = slip.yard(4, 2, 4);
		Vec3 above = slip.ship.toWorld(Vec3.atCenterOf(middle).add(0, 0.8, 0));
		slip.level.addFreshEntity(new ItemEntity(slip.level, above.x, above.y, above.z, new ItemStack(Items.DIAMOND), 0, 0, 0));
		test.runAtTickTime(40, () -> slip.level.addFreshEntity(PackageEntity.fromItemStack(slip.level, above, PackageItem.containing(List.of(new ItemStack(Items.EMERALD))))));
		test.runAtTickTime(45, () -> slip.ship.body().setVelocity(new Vec3(2, 0, 1)));
		test.runAtTickTime(160, () -> {
			AABB all = slip.ship.bounds().inflate(6);
			List<ItemEntity> items = slip.level.getEntitiesOfClass(ItemEntity.class, all, one -> one.getItem().is(Items.DIAMOND));
			List<PackageEntity> boxes = slip.level.getEntitiesOfClass(PackageEntity.class, all, any -> true);
			slip.check(items.size() == 1 && boxes.size() == 1, "алмазов %d, посылок %d", items.size(), boxes.size());
			double item = Math.abs(slip.ship.toYard(items.getFirst().position()).z - middle.getZ() - 0.5), box = Math.abs(slip.ship.toYard(boxes.getFirst().position()).z - middle.getZ() - 0.5);
			slip.check(item > 1.5 && box > 1.5, "алмаз уехал на %.2f, посылка на %.2f", item, box);
			items.getFirst().discard();
			boxes.getFirst().discard();
			slip.done();
		});
	}

	/** Лента Create на земле везёт ящик-корабль туда же, куда вещи, и с той же скоростью. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_belt_carries_a_crate(GameTestHelper test) {
		Slip slip = new Slip(test);
		BlockState shaft = AllBlocks.SHAFT.defaultBlockState().setValue(ShaftBlock.AXIS, Direction.Axis.X);
		slip.put(4, 2, 1, shaft);
		slip.put(4, 2, 7, shaft);
		BeltConnectorItem.createBelts(slip.level, slip.at(4, 2, 1), slip.at(4, 2, 7));
		slip.motor(3, 2, 1, Direction.EAST, 32);
		slip.put(4, 4, 4, Blocks.OAK_PLANKS.defaultBlockState());
		try {
			slip.ship = Construct.assemble(slip.level, List.of(slip.at(4, 4, 4)));
		} catch (AssemblyException refused) {
			throw test.assertionException(refused.reason());
		}
		test.runAtTickTime(40, () -> {
			BeltBlockEntity belt = (BeltBlockEntity) slip.level.getBlockEntity(slip.at(4, 2, 4));
			Vec3 way = belt.getMovementFacing().getUnitVec3().scale(Math.abs(belt.getBeltMovementSpeed()) * 20);
			slip.check(way.length() > 1, "лента стоит");
			slip.check(slip.ship.velocity().distanceTo(way) < 0.1, "лента %s, ящик %s", way, slip.ship.velocity());
			slip.done();
		});
	}

	/** Квадрокоптер Log: палуба из обшивки в два слоя, маховик и четыре винта по четыре паруса. На полных оборотах он обязан взлететь. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void four_rotors_lift_a_ship(GameTestHelper test) {
		Slip slip = new Slip(test);
		for (BlockPos pos : BlockPos.betweenClosed(slip.at(1, 1, 1), slip.at(7, 2, 7))) {
			slip.level.setBlockAndUpdate(pos, AllBlocks.ANDESITE_CASING.defaultBlockState());
		}
		slip.motor(4, 3, 4, Direction.UP, 256);
		slip.put(4, 4, 4, AllBlocks.FLYWHEEL.defaultBlockState());
		for (int x : new int[] {2, 6}) {
			for (int z : new int[] {2, 6}) {
				// вращение вперёд толкает вверх
				slip.motor(x, 2, z, Direction.UP, 256);
				slip.put(x, 3, z, AllBlocks.MECHANICAL_BEARING.defaultBlockState().setValue(BearingBlock.FACING, Direction.UP));
				slip.put(x, 4, z, AllBlocks.ANDESITE_CASING.defaultBlockState());
				for (Direction side : Direction.Plane.HORIZONTAL) {
					slip.put(x + side.getStepX(), 4, z + side.getStepZ(), AllBlocks.SAIL.defaultBlockState().setValue(SailBlock.FACING, Direction.UP));
				}
			}
		}
		slip.launch(false);
		slip.ship.body().setGravity(1);
		double from = slip.ship.body().center().y;
		BlockPos[] bearings = {slip.yard(2, 3, 2), slip.yard(2, 3, 6), slip.yard(6, 3, 2), slip.yard(6, 3, 6)}, motor = {slip.yard(2, 2, 2)};
		test.runAtTickTime(5, () -> {
			for (BlockPos bearing : bearings) {
				((MechanicalBearingAccessor) slip.level.getBlockEntity(bearing)).dragonfly$assemble(true);
			}
		});
		test.runAtTickTime(100, () -> {
			double rose = slip.ship.body().center().y - from, mass = slip.ship.body().mass();
			System.out.printf(Locale.ROOT, "ВИНТЫ: вес %.0f кг, тяга %.0f Н каждый, поднялся на %.1f%n", mass, Devices.force(slip.level, bearings[0], 0), rose);
			slip.speed(motor[0], -256);
			slip.check(rose > 5, "вес %.0f кг, тяга %.0f Н, поднялся на %.2f", mass, Devices.force(slip.level, bearings[0], 0), rose);
		});
		// маховик держит палубу ровно, поэтому крен набирается не сразу
		test.runAtTickTime(125, () -> {
			double turned = slip.level.getBlockEntity(bearings[0]) instanceof MechanicalBearingBlockEntity one ? one.getSpeed() : 0;
			slip.check(turned < 0, "мотор не послушался: %.0f", turned);
			slip.check(slip.ship.body().spin().length() > 5, "один винт крутят обратно, а корабль не кренится: %s", slip.ship.body().spin());
			slip.done();
		});
	}

	/** Полный бак тяжелее пустого ровно на вес воды. */
	@GameTest(maxTicks = 60, skyAccess = true)
	public void a_full_tank_is_heavy(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.put(4, 2, 4, AllBlocks.FLUID_TANK.defaultBlockState());
		slip.launch(false);
		double[] dry = new double[1];
		test.runAtTickTime(5, () -> {
			dry[0] = slip.ship.body().mass();
			FluidTankBlockEntity tank = (FluidTankBlockEntity) slip.level.getBlockEntity(slip.yard(4, 2, 4));
			tank.getTankInventory().setFluid(new FluidStack(Fluids.WATER, FluidTankBlockEntity.getCapacityMultiplier() / 2));
			tank.getTankInventory().markDirty();
		});
		test.runAtTickTime(10, () -> {
			double more = slip.ship.body().mass() - dry[0];
			slip.check(Math.abs(more - 500) < 1, "полбака прибавили %.1f кг", more);
			slip.done();
		});
	}

	/** Бур у края корабля грызёт землю за бортом, а не пустую клетку рядом с собой, и дальше соседнего блока не лезет. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_drill_bites_the_ground_outside(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.motor(6, 2, 4, Direction.EAST, 128);
		slip.put(7, 2, 4, AllBlocks.MECHANICAL_DRILL.defaultBlockState().setValue(DrillBlock.FACING, Direction.EAST));
		slip.launch(false);
		slip.ship.body().setPinned(true);
		slip.put(8, 2, 4, Blocks.DIRT.defaultBlockState());
		slip.put(9, 2, 4, Blocks.DIRT.defaultBlockState());
		test.succeedWhen(() -> {
			slip.check(slip.level.getBlockState(slip.at(8, 2, 4)).isAir(), "земля за бортом цела");
			slip.check(slip.level.getBlockState(slip.at(9, 2, 4)).is(Blocks.DIRT), "бур достал через блок");
			slip.ship.remove();
		});
	}

	/** Размещатель на повёрнутом корабле ставит тыкву лицом туда же, куда поставил бы на земле, если смотреть от корабля. */
	@GameTest(maxTicks = 200, skyAccess = true)
	public void a_deployer_places_by_the_ship(GameTestHelper test) {
		Slip slip = new Slip(test);
		for (int z : new int[] {2, 6}) {
			slip.put(3, 2, z, AllBlocks.DEPLOYER.defaultBlockState().setValue(DeployerBlock.FACING, Direction.EAST).setValue(DirectionalAxisKineticBlock.AXIS_ALONG_FIRST_COORDINATE, true));
			slip.motor(3, 1, z, Direction.UP, 0);
		}
		// одно и то же дважды: сперва в мире, потом на корабле
		test.runAtTickTime(5, () -> arm(slip, slip.at(3, 2, 2), slip.at(3, 1, 2)));
		BlockState[] ashore = new BlockState[1];
		test.runAtTickTime(60, () -> {
			ashore[0] = slip.level.getBlockState(slip.at(5, 2, 2));
			slip.check(ashore[0].is(Blocks.CARVED_PUMPKIN), "и в мире не поставил: %s", ashore[0]);
			slip.launch(false);
		});
		test.runAtTickTime(64, () -> {
			// над стенами: между ними ему не повернуться
			slip.ship.body().setVelocity(new Vec3(0, 20, 0));
		});
		test.runAtTickTime(78, () -> {
			slip.ship.body().setVelocity(Vec3.ZERO);
			slip.ship.body().setSpin(new Vec3(0, 100, 0));
		});
		test.runAtTickTime(98, () -> slip.ship.body().setPinned(true));
		BlockPos[] home = new BlockPos[1];
		test.runAtTickTime(61, () -> home[0] = slip.ship.toYard(slip.at(5, 2, 6)));
		test.runAtTickTime(100, () -> {
			// корабль уже повёрнут, и клетки надо брать от двора
			BlockPos deployer = home[0].west(2);
			arm(slip, deployer, deployer.below());
		});
		test.runAtTickTime(165, () -> {
			BlockState aboard = slip.level.getBlockState(home[0]);
			slip.check(slip.ship.turnToWorld(new Vec3(1, 0, 0)).x < 0.5, "корабль не повернулся: бок смотрит на %s, вращается на %s", slip.ship.turnToWorld(new Vec3(1, 0, 0)), slip.ship.body().spin());
			slip.check(aboard.equals(ashore[0]), "в мире %s, на корабле %s", ashore[0], aboard);
			slip.done();
		});
	}

	private static void arm(Slip slip, BlockPos deployer, BlockPos motor) {
		if (slip.level.getBlockEntity(deployer) instanceof DeployerBlockEntity one && one.getPlayer() != null) {
			one.getPlayer().cast().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.CARVED_PUMPKIN));
			slip.speed(motor, 128);
		}
	}

	/** Клей переезжает со своими блоками на корабль и обратно, и он всё тот же один. */
	@GameTest(maxTicks = 300, skyAccess = true)
	public void glue_goes_with_its_blocks(GameTestHelper test) {
		Slip slip = new Slip(test);
		slip.put(4, 2, 4, Blocks.IRON_BLOCK.defaultBlockState());
		slip.put(4, 3, 4, Blocks.IRON_BLOCK.defaultBlockState());
		slip.glue(4, 2, 4, 4, 3, 4);
		slip.launch(false);
		test.runAtTickTime(5, () -> {
			AABB there = new AABB(slip.yard(4, 2, 4)).expandTowards(0, 1, 0);
			slip.check(glued(slip, there) == 1 && glued(slip, new AABB(slip.at(4, 2, 4))) == 0, "клея на корабле %d, на старом месте %d", glued(slip, there), glued(slip, new AABB(slip.at(4, 2, 4))));
			try {
				slip.ship.land();
			} catch (AssemblyException refused) {
				throw test.assertionException(refused.reason());
			}
		});
		test.succeedWhen(() -> {
			slip.check(slip.ship != null && !slip.ship.exists(), "ещё не сел");
			slip.check(slip.level.getBlockState(slip.at(4, 3, 4)).is(Blocks.IRON_BLOCK), "сел не туда");
			slip.check(glued(slip, new AABB(slip.at(4, 2, 4)).expandTowards(0, 1, 0)) == 1, "клея на земле %d", glued(slip, new AABB(slip.at(4, 2, 4)).expandTowards(0, 1, 0)));
		});
	}

	private static int glued(Slip slip, AABB box) {
		return slip.level.getEntitiesOfClass(SuperGlueEntity.class, box.deflate(0.1), one -> one.getBoundingBox().equals(box) || one.getBoundingBox().intersects(box.deflate(0.1))).size();
	}
}
