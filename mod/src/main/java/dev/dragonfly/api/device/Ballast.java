package dev.dragonfly.api.device;

import dev.dragonfly.device.Load;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import org.jetbrains.annotations.ApiStatus;

/**
 * Груз: сколько блок весит сверх себя самого. Вода в баке, руда в бункере, лопасти на подшипнике.
 *
 * <pre>{@code
 * Ballast.kilograms(800)                                        // в середине блока
 * Ballast.kilograms(6750).at(1.5, 0.375, 1.5).size(3, 0.75, 3)  // вода на дне бака 3×3
 * }</pre>
 *
 * <p>Это коробка, набитая ровно, со сторонами вдоль осей корабля. Вес и место можно менять хоть каждый тик: блоки от этого не дёрнутся, сместится
 * только середина масс. Тот же самый груз спящий корабль не будит. Перетекать при крене он не умеет.
 */
@ApiStatus.NonExtendable
public interface Ballast extends Device {
	/** @param mass кг. Кубометр воды — тысяча, камня — две тысячи шестьсот */
	static Ballast kilograms(double mass) {
		return Load.of(mass);
	}

	/** Сколько весит такой блок на корабле, кг: по его форме и материалу. Вода в нём считается тоже. */
	static double weight(BlockState state) {
		return Load.weight(state);
	}

	/** Сколько весит кубический блок, налитый доверху этой жидкостью, кг. */
	static double weight(Fluid fluid) {
		return Load.weight(fluid);
	}

	/** Середина груза, от нижнего угла блока. Сначала — середина самого блока. */
	Ballast at(double x, double y, double z);

	/** Стороны, блоков: чем груз длиннее, тем труднее корабль повернуть. Сначала — один блок. */
	Ballast size(double x, double y, double z);
}
