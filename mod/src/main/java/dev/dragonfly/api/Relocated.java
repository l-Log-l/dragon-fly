package dev.dragonfly.api;

import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;

/**
 * Для блок-сущности, которая помнит чужие места: дверь, к которой привязана кнопка, сундук, откуда брать. Собрали постройку, отвалился кусок,
 * сел корабль — и адреса у блоков другие.
 *
 * <pre>{@code
 * public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
 * 	door = moved.apply(door);
 * 	side = turn.rotate(side);
 * }
 * }</pre>
 *
 * <p>Кто сам не переезжал, а помнит переехавших, узнаёт об этом из {@link ConstructEvents#RELOCATED}.
 */
public interface Relocated {
	/**
	 * Она уже на новом месте, прочла свои данные и помнит в них прежние адреса.
	 *
	 * @param moved новый адрес по прежнему; кто никуда не ехал, у того он тот же
	 * @param turn  на сколько все они повернулись вокруг вертикали
	 */
	void relocated(UnaryOperator<BlockPos> moved, Rotation turn);
}
