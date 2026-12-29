package dev.dragonfly.api.device;

import dev.dragonfly.device.Tread;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Бегущая поверхность: лента, гусеница, каток. Блок стоит, а грань его едет, и всё, что на неё легло, трение везёт за собой.
 *
 * <pre>{@code
 * Surface.belt(state.getValue(FACING), 3)              // лента: верх едет вперёд, а низ — назад
 * Surface.sliding(new Vec3(0, 0, 2))                   // все грани едут в одну сторону
 * Surface.still().friction(0.02)                       // просто скользкий блок
 * }</pre>
 *
 * <p>В отличие от остальных устройств работает и просто на земле, без корабля. На корабле же действует и третий закон: лента везёт ящик вперёд, а
 * корабль подаётся назад. Поэтому корабль с лентами на днище едет, как на гусеницах, а ленты по бортам, бегущие врозь, разворачивают его на месте.
 *
 * <p>Возит она конструкции. Игроков, мобов и вещи пусть двигает сам мод: у игры для них свои правила.
 */
@ApiStatus.NonExtendable
public interface Surface extends Device {
	/**
	 * Лента огибает блок: верх едет вперёд, передняя грань — вниз, низ — назад.
	 *
	 * @param speed блоков в секунду; меньше нуля — обратно
	 */
	static Surface belt(Direction forward, double speed) {
		return Tread.belt(forward, speed);
	}

	/** Каток или лента на валу с такой осью: крутится по правилу буравчика. Скорость — у самой поверхности, блоков в секунду. */
	static Surface around(Direction axis, double speed) {
		return Tread.around(axis.getUnitVec3(), speed);
	}

	/** Все грани едут с одной скоростью, блоков в секунду, в осях корабля. */
	static Surface sliding(Vec3 speed) {
		return Tread.sliding(speed);
	}

	/** Никуда не едет: только ради {@link #friction}. */
	static Surface still() {
		return Tread.sliding(Vec3.ZERO);
	}

	/** Своё трение вместо того, что у материала блока: 0 — скользит, 0,65 — камень, 1 — резина. У двоих соприкоснувшихся верно меньшее. */
	Surface friction(double friction);
}
