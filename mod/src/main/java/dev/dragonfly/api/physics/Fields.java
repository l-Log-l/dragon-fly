package dev.dragonfly.api.physics;

import dev.dragonfly.construct.Physics;
import dev.dragonfly.construct.Winds;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Поля: ветер и притяжение, которые в каждом месте свои. Струя над вулканом, буря, магнит, чёрная дыра.
 *
 * <pre>{@code
 * Fields.wind((level, at) -> level.isThundering() ? new Vec3(12, 0, 0) : Vec3.ZERO);
 * Fields.pull((level, at) -> hole.subtract(at).normalize().scale(4000 / hole.distanceToSqr(at)));
 * }</pre>
 *
 * <p>Спрашивают раз в тик о середине каждого корабля, поэтому отвечать надо быстро, а мир не менять. Несколько полей складываются. Ветер давит на
 * паруса, крылья и борта и сносит винты; притяжение тянет весь корабль разом. Существ и вещи двигает сам мод.
 *
 * <p>Постоянный ветер и тяготение целого измерения проще назвать датапаком: {@code data/<мод>/dragonfly/dimensions/*.json}.
 */
public final class Fields {
	private Fields() {
	}

	/** Поле: чему оно равно в этом месте мира. */
	@FunctionalInterface
	public interface Field {
		Vec3 at(ServerLevel level, Vec3 place);
	}

	/** Ветер, блоков в секунду. Звать из {@code onInitialize}. */
	public static void wind(Field field) {
		Winds.WIND.add(field);
	}

	/** Притяжение: ускорение, блоков/с². Обычное тяготение — 9,81 вниз, и оно остаётся. */
	public static void pull(Field field) {
		Winds.PULL.add(field);
	}

	/** Во сколько раз воздух здесь плотнее, чем у моря в Верхнем мире: с высотой его меньше, а в пустоте — ноль. */
	public static double air(Level level, Vec3 place) {
		return Physics.air(level, place.y);
	}

	/** Тяготение этого измерения, блоков/с²; больше нуля — вниз. */
	public static double gravity(Level level) {
		return Physics.gravity(level);
	}

	/** Какой ветер дует здесь сейчас, вместе с ветром измерения: для флагов, дыма и мельниц. */
	public static Vec3 windAt(ServerLevel level, Vec3 place) {
		return Winds.at(level, place);
	}
}
