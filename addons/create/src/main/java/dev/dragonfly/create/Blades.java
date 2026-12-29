package dev.dragonfly.create;

import com.zurrtum.create.AllBlockTags;
import com.zurrtum.create.content.contraptions.bearing.BearingBlock;
import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import com.zurrtum.create.content.kinetics.fan.EncasedFanBlockEntity;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Thrust;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Лопасти. Подшипник, который крутит паруса, на корабле — винт. Парус вдвое дальше от оси держит вчетверо сильнее, а тяга растёт ровно с оборотами: у
 * настоящего винта она росла бы как их квадрат, и от водяного колеса не взлетел бы никто. Быстрее, чем на свой размах за оборот, винт корабль не разгонит.
 *
 * <p>Правят винтом обороты и паруса: крутят быстрее — тянет сильнее, крутят в другую сторону — толкает в другую. Вращение вперёд толкает вверх, а
 * винт на боку — в сторону роста координаты корабля. Пульт не нужен: он лишь убавляет тягу, когда корабль просят висеть или идти медленнее.
 */
final class Blades {
	/** Плотность воздуха, кг/м³. */
	private static final double AIR = 1.225;
	/** Во столько раз лопасть и струя держат сильнее настоящих: корабли из цельных брёвен, а четыре паруса на полных оборотах должны поднимать дом. */
	private static final double LIFT = 100;
	/** Той же мощностью вода толкает сильнее: как корень кубический из того, во сколько раз она плотнее. */
	private static final double WATER = 9.4;
	/** Струя вентилятора на полных 256 оборотах, блоков в секунду. */
	private static final double JET = 30, FULL = 256;

	private Blades() {
	}

	static @Nullable Device rotor(ServerLevel level, BlockPos pos, BlockState state) {
		if (!(level.getBlockEntity(pos) instanceof MechanicalBearingBlockEntity bearing) || bearing.getSpeed() == 0 || bearing.getMovedContraption() == null
				|| bearing.getMovedContraption().getContraption() == null) {
			return null;
		}
		Direction facing = state.getValue(BearingBlock.FACING);
		double swept = 0, tip = 0;
		for (StructureBlockInfo part : bearing.getMovedContraption().getContraption().getBlocks().values()) {
			if (part.state().is(AllBlockTags.WINDMILL_SAILS)) {
				BlockPos at = part.pos();
				double far = at.distSqr(BlockPos.ZERO) - Math.pow(facing.getAxis().choose(at.getX(), at.getY(), at.getZ()), 2);
				swept += far;
				tip = Math.max(tip, far);
			}
		}
		if (swept == 0) {
			return null;
		}
		double turns = Math.abs(bearing.getSpeed()) / 60, spin = turns * 2 * Math.PI;
		double force = LIFT * AIR / 2 * spin * FULL / 60 * 2 * Math.PI * swept, fades = (2 * Math.sqrt(tip) + 1) * turns;
		Thrust air = Thrust.along(push(bearing, facing)).newtons(force).fades(fades).power(1).steered(0, 1)
				.at(0.5 + facing.getStepX(), 0.5 + facing.getStepY(), 0.5 + facing.getStepZ());
		return Device.all(air.inAir(), air.newtons(force * WATER).fades(fades).inWater());
	}

	static @Nullable Device fan(EncasedFanBlockEntity fan) {
		Direction flow = fan.getAirFlowDirection();
		if (flow == null) {
			return null;
		}
		double jet = JET * Math.abs(fan.getSpeed()) / FULL;
		return Thrust.along(flow.getOpposite()).newtons(LIFT * AIR * jet * jet).fades(jet).inAir();
	}

	/** Куда и с какой силой толкает сейчас этот винт или вентилятор, Н, в осях мира; {@code null} — он не толкает. Знают и сервер, и игрок. */
	static @Nullable Vec3 now(Level level, BlockPos pos) {
		Construct ship = Construct.at(level, pos);
		BlockEntity drive = level.getBlockEntity(pos);
		Direction way = drive instanceof MechanicalBearingBlockEntity bearing ? push(bearing, bearing.getBlockState().getValue(BearingBlock.FACING))
				: drive instanceof EncasedFanBlockEntity fan && fan.getAirFlowDirection() != null ? fan.getAirFlowDirection().getOpposite() : null;
		if (ship == null || way == null) {
			return null;
		}
		return ship.turnToWorld(way).scale(Devices.force(level, pos, 0) + (drive instanceof EncasedFanBlockEntity ? 0 : Devices.force(level, pos, 1)));
	}

	private static Direction push(MechanicalBearingBlockEntity bearing, Direction facing) {
		return KineticBlockEntity.convertToDirection(bearing.getSpeed(), facing) > 0 ? facing : facing.getOpposite();
	}
}
