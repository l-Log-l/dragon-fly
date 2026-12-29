package dev.dragonfly.construct;

import dev.dragonfly.Faults;
import dev.dragonfly.api.physics.Fields.Field;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.terrain.Dimensions;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Ветер и притяжение там, где корабль сейчас. Движку говорят, лишь когда они заметно сменились: иначе от каждого дуновения просыпались бы все. */
public final class Winds {
	public static final List<Field> WIND = new CopyOnWriteArrayList<>(), PULL = new CopyOnWriteArrayList<>();
	/** Меньшей перемены корабль не заметит: блоков/с и блоков/с², и доля от самой величины. */
	private static final double GUST = 0.1, TUG = 0.02, SHARE = 0.02;
	/** Сильнее не бывает. */
	private static final double MOST = 5000;

	private Vec3 wind = Vec3.ZERO, pull = Vec3.ZERO;

	/** Какой ветер дует здесь, вместе с ветром измерения. */
	public static Vec3 at(ServerLevel level, Vec3 place) {
		return sum(WIND, level, place).add(Dimensions.of(level).wind());
	}

	private static Vec3 sum(List<Field> fields, ServerLevel level, Vec3 place) {
		Vec3[] all = {Vec3.ZERO};
		for (Field field : fields) {
			Faults.call(field, () -> {
				Vec3 here = Numbers.finite(field.at(level, place), "поле");
				all[0] = all[0].add(here);
			});
		}
		double size = all[0].length();
		return size > MOST ? all[0].scale(MOST / size) : all[0];
	}

	/** Движок новый: он не знает ничего. */
	void forget() {
		wind = pull = Vec3.ZERO;
	}

	void tell(Orders orders, ServerConstruct ship) {
		if (WIND.isEmpty() && PULL.isEmpty()) {
			return;
		}
		Vec3 center = ship.center(), at = ship.frame().out(center.x, center.y, center.z);
		Vec3 blows = sum(WIND, ship.level(), at), pulls = sum(PULL, ship.level(), at);
		if (stirs(wind, blows, GUST) || stirs(pull, pulls, TUG)) {
			wind = blows;
			pull = pulls;
			orders.climate(ship.id, (float) wind.x, (float) wind.y, (float) wind.z, (float) pull.x, (float) pull.y, (float) pull.z);
		}
	}

	private static boolean stirs(Vec3 was, Vec3 now, double least) {
		// стихло совсем — это надо сказать, как бы слабо ни дуло
		return !now.equals(was) && (now.equals(Vec3.ZERO) || now.distanceTo(was) > Math.max(least, SHARE * was.length()));
	}
}
