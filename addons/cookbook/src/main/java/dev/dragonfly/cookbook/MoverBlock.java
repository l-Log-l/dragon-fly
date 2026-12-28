package dev.dragonfly.cookbook;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/**
 * Рецепт: привод. Появился сигнал — всё, что держится за блок перед ним, отделяется и движется, пропал — возвращается и снова становится
 * блоками. Как именно двигать, говорят наследники: {@link BearingBlock} крутит, {@link LiftBlock} возит.
 */
abstract class MoverBlock extends MachineBlock {
	MoverBlock(Properties properties) {
		super(properties);
	}

	//region mover
	/** Каким соединением держать. */
	abstract Joint.Plan join(Hook here, Hook there, Direction way);

	/** Каким мотором двигать: есть сигнал — работать, нет — вернуться в {@code home}. */
	abstract Motor motor(int signal, double home);

	/** Ближайшее место, где можно остановиться. */
	abstract double home(double position);

	@Override
	int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
		// своё соединение: за этот же блок может держаться и чужое, если он сам на чьём-то подшипнике
		Joint joint = Joint.at(level, pos).stream().filter(one -> pos.equals(one.a().pos())).findFirst().orElse(null);
		if (joint == null) {
			if (signal == 0) {
				return 0;
			}
			// оба блока пока стоят вместе, и соединение ждёт. Уедет один — крючок уедет за ним
			joint = join(Hook.block(pos, way), Hook.block(pos.relative(way)), way).add(level);
		}
		BlockPos held = joint.b().pos();
		Construct part = Construct.at(level, held);
		if (part == null && Construct.aboard(held)) {
			// рядом давно никого, и она легла на диск: подождём
			return 20;
		}
		boolean apart = part != Construct.at(level, pos);
		if (signal > 0 && !apart) {
			try {
				// забрать всё, что держится за тот блок. Стена, на которой висит сам привод, остаётся: она не дальше него
				int ahead = way.getAxisDirection().getStep();
				Construct.launch(level, held, at -> at.subtract(pos).get(way.getAxis()) * ahead <= 0);
			} catch (AssemblyException refused) {
				level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 1, 1.2F);
				return 0;
			}
		}
		double home = home(joint.position());
		// мотор включают один раз, дальше он работает сам. Такой же, какой уже стоит, ничего не меняет
		joint.motor(motor(signal, home));
		if (signal == 0 && (!apart || Math.abs(joint.position() - home) < 0.01)) {
			if (!apart || Construct.aboard(pos)) {
				// уже блоки мира, а на корабле пусть держит мотор
				return 0;
			}
			try {
				part.land();
			} catch (AssemblyException busy) {
				// ещё движется или место занято: попробует снова
			}
		}
		return 2;
	}
	//endregion
}
