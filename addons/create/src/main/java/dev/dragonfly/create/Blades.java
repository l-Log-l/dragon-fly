package dev.dragonfly.create;

import com.zurrtum.create.AllBlockTags;
import com.zurrtum.create.content.contraptions.bearing.BearingBlock;
import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import com.zurrtum.create.content.kinetics.fan.EncasedFanBlockEntity;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Thrust;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import org.jspecify.annotations.Nullable;

/**
 * Лопасти. Подшипник, который крутит паруса, на корабле — винт. Каждый парус режет воздух со своей скоростью, и тянет он как её квадрат: втрое дальше от оси —
 * вдевятеро сильнее. Быстрее, чем на свой размах за оборот, винт корабль не разгонит. В какую сторону погонит воздух, решает то же, что у вентилятора: куда
 * смотрит подшипник и в какую сторону его крутят.
 */
final class Blades {
	/** Плотность воздуха, кг/м³. */
	private static final double AIR = 1.225;
	/** Во столько раз парус держит сильнее настоящего: корабли из цельных брёвен. */
	private static final double LIFT = 10;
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
		double force = LIFT * AIR / 2 * spin * spin * swept, fades = (2 * Math.sqrt(tip) + 1) * turns;
		Thrust air = Thrust.along(push(bearing, facing)).newtons(force).fades(fades).power(1).steered(-1, 1)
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

	/** Куда толкает: навстречу воздуху, который погнали. */
	private static Direction push(KineticBlockEntity drive, Direction facing) {
		return KineticBlockEntity.convertToDirection(drive.getSpeed(), facing) > 0 ? facing.getOpposite() : facing;
	}
}
