package dev.dragonfly.create;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.content.contraptions.bearing.SailBlock;
import com.zurrtum.create.content.kinetics.belt.BeltBlock;
import com.zurrtum.create.content.kinetics.belt.BeltBlockEntity;
import com.zurrtum.create.content.kinetics.fan.EncasedFanBlockEntity;
import com.zurrtum.create.content.kinetics.flywheel.FlywheelBlockEntity;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.api.device.Surface;
import dev.dragonfly.api.device.Wing;
import java.util.List;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;

/**
 * Create на кораблях. Механизмы переезжают на корабль и с него не останавливаясь, подшипники и поршни на нём крутят и двигают, а паруса, лопасти, вентиляторы и
 * маховики для корабля — то, чем он летает.
 */
public final class Machines implements ModInitializer {
	/** Парус держит поток десятью такими же: воздух настоящий, а корабли из цельных брёвен. */
	private static final double SAIL = 10, SPAN = 6;
	/** Сколько держит маховик на каждый оборот в минуту, Н·м. */
	private static final double SPIN = 2_000;

	@Override
	public void onInitialize() {
		Later.register();
		Contraptions.register();
		Cab.register();
		ConstructEvents.RELOCATED.register((level, moved) -> {
			Relocation.settle(level, moved);
			Rails.relocated(level, moved);
		});
		ConstructEvents.FOLD.register(ship -> {
			Launched.fold(ship);
			Contraptions.fold(ship);
			Rails.fold(ship);
		});
		ConstructEvents.APPEARED.register(Rails::appeared);
		ConstructEvents.GONE.register(Contraptions::gone);
		ConstructEvents.TICK.register(Contraptions::tick);
		Scales.register();
		ConstructEvents.TICK.register(Scales::tick);
		ConstructEvents.GLUED.register(GlueAreas::glued);

		for (Block block : BuiltInRegistries.BLOCK) {
			if (block instanceof SailBlock sail && !sail.isFrame()) {
				Devices.define(sail, (level, pos, state) -> Wing.across(state.getValue(SailBlock.FACING)).area(SAIL).aspect(SPAN));
			}
		}
		Devices.define(AllBlocks.MECHANICAL_BEARING, (level, pos, state) -> {
			// место лопастей — первое, вертятся они или нет: по нему о них и спрашивают
			Device[] hung = Burden.on(level, pos);
			return hung.length == 0 ? null : Device.all(Blades.rotor(level, pos, state), Device.all(hung));
		});
		for (Block holder : List.of(AllBlocks.WINDMILL_BEARING, AllBlocks.CLOCKWORK_BEARING, AllBlocks.MECHANICAL_PISTON, AllBlocks.STICKY_MECHANICAL_PISTON,
				AllBlocks.ROPE_PULLEY, AllBlocks.ELEVATOR_PULLEY, AllBlocks.GANTRY_SHAFT)) {
			Devices.define(holder, Burden::hung);
		}
		Devices.define(AllBlocks.BELT, (level, pos, state) -> level.getBlockEntity(pos) instanceof BeltBlockEntity belt && belt.getSpeed() != 0
				? Surface.around(Direction.get(Direction.AxisDirection.POSITIVE, ((BeltBlock) state.getBlock()).getRotationAxis(state)), belt.getBeltMovementSpeed() * 20) : null);
		Devices.define(AllBlocks.FLUID_TANK, Burden::tank);
		Devices.define(AllBlocks.CREATIVE_FLUID_TANK, Burden::tank);
		Devices.define(AllBlocks.ENCASED_FAN, (level, pos, state) -> level.getBlockEntity(pos) instanceof EncasedFanBlockEntity fan ? Blades.fan(fan) : null);
		Devices.define(AllBlocks.FLYWHEEL, (level, pos, state) -> level.getBlockEntity(pos) instanceof FlywheelBlockEntity wheel && wheel.getSpeed() != 0
				? Gyro.of(SPIN * Math.abs(wheel.getSpeed())).still() : null);
		Devices.define(AllBlocks.TRAIN_CONTROLS, Cab::helm);
	}
}
