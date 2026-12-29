package dev.dragonfly.create;

import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.ControlledContraptionEntity;
import com.zurrtum.create.content.fluids.tank.FluidTankBlockEntity;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Device;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Вес того, чего среди блоков корабля нет. Блоки постройки сняты с палубы, но корабль их везёт: они висят на своём подшипнике или поршне. И вода в
 * баке: она лежит снизу, поэтому корабль с полупустым баком сидит глубже, а не опрокидывается.
 */
final class Burden {
	private static final Map<Contraption, Mass> KNOWN = new WeakHashMap<>();
	/** С такой точностью, долей блока, помнят место и размер: мельче — и крутящаяся постройка тревожила бы корабль каждый тик. */
	private static final double GRAIN = 16;

	/**
	 * Вес постройки в её собственных осях.
	 *
	 * @param blocks сколько было блоков, когда взвешивали
	 * @param middle середина масс
	 * @param spread средний квадрат расстояния до неё по каждой оси
	 */
	private record Mass(int blocks, double all, Vec3 middle, Vec3 spread) {
		static Mass of(Contraption contraption) {
			double all = 0;
			Vec3 first = Vec3.ZERO, second = Vec3.ZERO;
			for (StructureBlockInfo part : contraption.getBlocks().values()) {
				double mass = Ballast.weight(part.state());
				Vec3 at = Vec3.atCenterOf(part.pos());
				all += mass;
				first = first.add(at.scale(mass));
				second = second.add(at.multiply(at).scale(mass));
			}
			Vec3 middle = all == 0 ? Vec3.ZERO : first.scale(1 / all);
			// у самого блока он — двенадцатая
			Vec3 spread = all == 0 ? Vec3.ZERO : second.scale(1 / all).subtract(middle.multiply(middle)).add(1 / 12.0, 1 / 12.0, 1 / 12.0);
			return new Mass(contraption.getBlocks().size(), all, middle, spread);
		}
	}

	private Burden() {
	}

	/** Всё, что висит на этом блоке. */
	static Device[] on(ServerLevel level, BlockPos pos) {
		return Contraptions.on(level, pos).stream().map(entity -> of(entity, pos)).toArray(Device[]::new);
	}

	static @Nullable Device hung(ServerLevel level, BlockPos pos, BlockState state) {
		Device[] all = on(level, pos);
		return all.length == 0 ? null : Device.all(all);
	}

	/** Сколько весит постройка, где и как широко, если смотреть от блока, который её держит. */
	static Ballast of(AbstractContraptionEntity entity, BlockPos hold) {
		Contraption contraption = entity.getContraption();
		Mass mass = KNOWN.get(contraption);
		if (mass == null || mass.blocks != contraption.getBlocks().size()) {
			mass = Mass.of(contraption);
			KNOWN.put(contraption, mass);
		}
		Vec3 at = entity.toGlobalVector(mass.middle, 1).subtract(Vec3.atLowerCornerOf(hold)), wide = Vec3.ZERO;
		if (entity instanceof ControlledContraptionEntity one && one.getRotationAxis() != null) {
			// вокруг своей оси она повёрнута как угодно: берём среднее, чтобы винт не дёргал корабль на каждом обороте
			Axis axis = one.getRotationAxis();
			double along = mass.spread.get(axis), across = (mass.spread.x + mass.spread.y + mass.spread.z - along) / 2;
			wide = new Vec3(across, across, across).with(axis, along);
		} else {
			for (Axis axis : Axis.values()) {
				Vec3 side = entity.applyRotation(Vec3.ZERO.with(axis, 1), 1);
				wide = wide.add(side.multiply(side).scale(mass.spread.get(axis)));
			}
		}
		return Ballast.kilograms(mass.all).at(grain(at.x), grain(at.y), grain(at.z)).size(side(wide.x), side(wide.y), side(wide.z));
	}

	private static double grain(double value) {
		return Math.round(value * GRAIN) / GRAIN;
	}

	/** Сторона ровной коробки с таким средним квадратом. */
	private static double side(double spread) {
		return grain(Math.sqrt(12 * Math.max(spread, 0)));
	}

	/**
	 * Жидкость в баке: говорит за неё его нижний угол. В блок бака Create входит восемь вёдер, но места там столько же, сколько в любом блоке, и полный
	 * весит как блок воды.
	 */
	static @Nullable Device tank(ServerLevel level, BlockPos pos, BlockState state) {
		if (!(level.getBlockEntity(pos) instanceof FluidTankBlockEntity tank) || !tank.isController() || tank.getTankInventory().getFluid().isEmpty()) {
			return null;
		}
		double wide = tank.getWidth(), deep = Math.clamp(tank.getFillState(), 0, 1) * tank.getHeight();
		return Ballast.kilograms(Ballast.weight(tank.getTankInventory().getFluid().getFluid()) * wide * wide * deep).at(wide / 2, deep / 2, wide / 2).size(wide, deep, wide);
	}
}
