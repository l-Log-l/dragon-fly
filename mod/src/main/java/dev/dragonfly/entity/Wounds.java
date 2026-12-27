package dev.dragonfly.entity;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Удары, которые ещё длятся. Сколько энергии конструкция вложила в тело, говорит движок. Тяжёлое давит не один тик, а больно должно быть за
 * всё сразу: пока раненый неуязвим, игре называют всю сумму, и она отнимает разницу.
 *
 * <p>Игрока ранит только то, что увидел его клиент: на сервере корабль чуть впереди и задел бы даже увернувшегося.
 */
public final class Wounds {
	/** Столько тиков удар помнят: за это время приходит и слово клиента. */
	private static final int LASTS = 20;
	/** Пока неуязвимости осталось больше, игра отнимает только разницу с прошлым ударом, тиков. */
	private static final int IMMUNE = 10;

	/** Прибавка, которую клиент игрока ещё не подтвердил. {@code height} — блоков высоты падения. */
	private record Doubt(long at, double height) {
	}

	private static final class Wound {
		final Deque<Doubt> doubts = new ArrayDeque<>();
		/** Сколько набралось, блоков высоты падения, и сколько из этого уже стало уроном. */
		double height;
		int paid;
		/** Когда прибавилось в последний раз и когда клиент сказал об ударе. */
		long last, seen = Long.MIN_VALUE / 2;
		/** Чей это удар и сверху ли он. */
		long by;
		boolean above;
	}

	private final ServerLevel level;
	private final Map<Entity, Wound> wounds = new IdentityHashMap<>();

	public Wounds(ServerLevel level) {
		this.level = level;
	}

	/**
	 * Конструкция {@code by} вложила в это существо энергию.
	 *
	 * @param energy Дж
	 * @param mass масса существа, кг
	 * @param above давила ли она сверху
	 */
	public void add(Entity struck, long by, double energy, double mass, boolean above) {
		long now = level.getGameTime();
		Wound wound = wound(struck, now);
		wound.last = now;
		wound.by = by;
		wound.above = above;
		double height = Blow.height(energy, mass);
		if (struck.getRootVehicle().isLocalInstanceAuthoritative() || now - wound.seen <= LASTS) {
			wound.height += height;
		} else {
			wound.doubts.add(new Doubt(now, height));
		}
	}

	private Wound wound(Entity struck, long now) {
		Wound wound = wounds.computeIfAbsent(struck, key -> new Wound());
		wound.doubts.removeIf(doubt -> now - doubt.at > LASTS);
		return wound;
	}

	/** Клиент игрока видел удар: всё, что движок насчитал ему и тем, кто с ним, — правда. */
	void seen(Entity struck) {
		long now = level.getGameTime();
		struck.getSelfAndPassengers().toList().forEach(one -> {
			Wound wound = wound(one, now);
			wound.last = wound.seen = now;
			wound.doubts.forEach(doubt -> wound.height += doubt.height);
			wound.doubts.clear();
			pay(one, wound);
		});
	}

	/** Раз в тик, когда всех уже перенесло: набравшееся становится уроном. */
	public void tick() {
		if (wounds.isEmpty()) {
			return;
		}
		long now = level.getGameTime();
		wounds.entrySet().removeIf(entry -> entry.getKey().isRemoved() || now - entry.getValue().last > LASTS);
		List<Entity> fresh = new ArrayList<>(wounds.keySet());
		fresh.removeIf(struck -> wounds.get(struck).last != now);
		fresh.forEach(struck -> pay(struck, wounds.get(struck)));
	}

	private void pay(Entity struck, Wound wound) {
		if (!(struck instanceof LivingEntity living) || living.invulnerableTime <= IMMUNE) {
			// прежний удар игра уже забыла
			wound.height -= wound.paid;
			wound.paid = 0;
		}
		int damage = Mth.floor(wound.height + Blow.SLIGHT);
		ServerConstruct wall = ServerConstructs.of(level).get(wound.by);
		if (damage > wound.paid && Blow.hurt(level, struck, wall, wound.above ? Blow.CRUSH : Blow.IMPACT, damage)) {
			wound.paid = damage;
		}
	}
}
