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
 * <p>Годится и существу, которое живёт среди блоков корабля (метка {@code #dragonfly:stays_in_yard}): область клея, постройка на подшипнике. Без него такое
 * существо едет за блоком, в чьей клетке стоит, вместе с седоками; а с ним — решает само, и место себе меняет тоже само. Зовут тех, кто рядом с переехавшими,
 * даже если его блоки остались; {@link #departs} существу не говорят.
 *
 * <p>Кто сам не переезжал, а помнит переехавших, узнаёт об этом из {@link ConstructEvents#RELOCATED}.
 */
public interface Relocated {
	/**
	 * Сейчас её снимут, а на новом месте поставят такую же, с теми же данными: они уже записаны. Пора отпустить то, что держит её на прежнем, но не
	 * разбирать: сеть, постройку на подшипнике, поток предметов. Для неё это как выгрузка чанка, а не как удар киркой.
	 */
	default void departs() {
	}

	/**
	 * Она уже на новом месте, прочла свои данные и помнит в них прежние адреса.
	 *
	 * @param moved новый адрес по прежнему; кто никуда не ехал, у того он тот же
	 * @param turn  на сколько все они повернулись вокруг вертикали
	 */
	void relocated(UnaryOperator<BlockPos> moved, Rotation turn);
}
