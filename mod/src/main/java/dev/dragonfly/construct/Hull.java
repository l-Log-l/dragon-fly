package dev.dragonfly.construct;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Тело из блоков, от удара которого гремит и пылит: корабль в мире или ящик на островке в настройках. */
public interface Hull {
	Frame frame();

	/** Коробка его блоков, от нуля. */
	AABB box();

	/** Прямая коробка мира, внутри которой оно всё. */
	AABB bounds();

	/** Точка двора — где она в мире. */
	Vec3 toWorld(double x, double y, double z);

	/** Точка мира — где она во дворе. */
	Vec3 toYard(double x, double y, double z);

	/** Скорость этого места тела, блоков за тик. */
	Vec3 speed(Vec3 at);
}
