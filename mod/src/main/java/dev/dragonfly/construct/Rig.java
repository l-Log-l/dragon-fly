package dev.dragonfly.construct;

import dev.dragonfly.device.Course;
import dev.dragonfly.device.DeviceBook;
import dev.dragonfly.device.Fitting;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Worked;
import dev.dragonfly.net.WorkPayload;
import it.unimi.dsi.fastutil.longs.Long2BooleanMap;
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Устройства конструкции: какие её блоки что с ней делают. Помнить тут нечего — это лишь то, что уже сказано движку: потерялось — блоки спросят
 * заново.
 *
 * <p>Спрашивают их только в конце тика, когда все ходы сделаны: отвечает чужой код, а посреди тика мир бывает недостроен.
 */
final class Rig {
	private final ServerConstruct ship;
	/** Что стоит в этой клетке двора; на месте {@code null} сейчас ничего. */
	private final Long2ObjectOpenHashMap<List<@Nullable Fitting>> places = new Long2ObjectOpenHashMap<>();
	/** Клетки, о которых надо спросить. {@code true} — сменился сам блок: движок мог уже и снять то, что на нём стояло, и сказать надо всё заново. */
	private final Long2BooleanOpenHashMap doubts = new Long2BooleanOpenHashMap();
	/** Секции, где надо спросить всех. */
	private final LongOpenHashSet unread = new LongOpenHashSet();
	/** Штурвалы, которым есть что сказать. Последний — тот, чей приказ сменился последним: его корабль и слушается. */
	private final LinkedHashMap<Works.Place, Course> helms = new LinkedHashMap<>();
	/** Какой из них знает движок и что он ему велел. */
	private Works.@Nullable Place steering;
	private @Nullable Course told;
	/** По какой книге и при каком тяготении обо всех рассказано. */
	private int edition = DeviceBook.edition();
	private double gravity = Double.NaN;
	/** Чья сила сменилась, а игроки об этом ещё не знают. */
	private final Object2FloatOpenHashMap<Works.Place> news = new Object2FloatOpenHashMap<>();

	Rig(ServerConstruct ship) {
		this.ship = ship;
	}

	/** В клетке двора теперь такой блок. */
	void changed(long cell, BlockState now) {
		if (DeviceBook.known(now) || places.containsKey(cell)) {
			doubts.put(cell, true);
		}
	}

	/** Блок в ней прежний, но делать может уже другое. */
	void doubt(long cell) {
		doubts.putIfAbsent(cell, false);
	}

	/** В этой секции двора могло смениться всё. */
	void reread(long section) {
		unread.add(section);
	}

	/** Есть ли на ней двигатели, о которых движок ещё не слышал. */
	boolean waits() {
		boolean[] found = {!doubts.isEmpty()};
		ship.each(unread, DeviceBook::known, (pos, state) -> found[0] = true);
		return found[0];
	}

	/** Движок не знает больше ничего: тела у него нет. */
	void forget() {
		places.clear();
		doubts.clear();
		helms.clear();
		steering = null;
		hush();
	}

	/** Движок начал отсчитывать силы заново: о тех, кто замолчал, он уже не скажет. */
	void hush() {
		List.copyOf(ship.works().all().keySet()).forEach(place -> work(place, 0));
	}

	/** Тяготение другое — и сила у того, кто держит столько-то килограммов, другая. Блоки спрашивать незачем: они ответили бы то же. */
	void weigh(Orders orders, double gravity) {
		if (this.gravity == gravity) {
			return;
		}
		this.gravity = gravity;
		for (Long2ObjectMap.Entry<List<@Nullable Fitting>> one : places.long2ObjectEntrySet()) {
			long cell = one.getLongKey();
			// о таких спросят и так: блока там может уже не быть
			if (doubts.containsKey(cell) || unread.contains(SectionPos.blockToSection(cell))) {
				continue;
			}
			for (int slot = 0; slot < one.getValue().size(); slot++) {
				Fitting fitting = one.getValue().get(slot);
				if (fitting != null && fitting.weighs() && !fitting.idle()) {
					fitting.fit(orders, ship.id, cell(new Works.Place(cell, slot)), slot, gravity);
				}
			}
		}
	}

	/** Спрашивает всех, кого надо, и рассказывает движку, что сменилось. */
	void tell(Orders orders, double gravity) {
		if (edition != DeviceBook.edition()) {
			edition = DeviceBook.edition();
			unread.addAll(ship.occupied());
			places.keySet().forEach(cell -> unread.add(SectionPos.blockToSection(cell)));
		}
		weigh(orders, gravity);
		if (!unread.isEmpty()) {
			places.keySet().forEach(cell -> {
				if (unread.contains(SectionPos.blockToSection(cell))) {
					doubts.put(cell, true);
				}
			});
			ship.each(unread, DeviceBook::known, (pos, state) -> doubts.put(pos.asLong(), true));
			unread.clear();
		}
		if (!doubts.isEmpty()) {
			// чужой код может и сам менять блоки: о тех спросят в следующем тике
			Long2BooleanOpenHashMap now = doubts.clone();
			doubts.clear();
			for (Long2BooleanMap.Entry one : now.long2BooleanEntrySet()) {
				if (ship.exists()) {
					ask(orders, one.getLongKey(), one.getBooleanValue());
				}
			}
			if (ship.exists()) {
				steer(orders);
			}
		}
	}

	private void ask(Orders orders, long cell, boolean fresh) {
		BlockPos pos = BlockPos.of(cell);
		List<@Nullable Fitting> now = DeviceBook.ask(ship.level(), pos, ship.state(pos));
		List<@Nullable Fitting> was = now.isEmpty() ? places.remove(cell) : places.put(cell, now);
		for (int slot = 0; slot < Math.max(now.size(), was == null ? 0 : was.size()); slot++) {
			fit(orders, new Works.Place(cell, slot), at(was, slot), at(now, slot), fresh);
		}
	}

	private static @Nullable Fitting at(@Nullable List<@Nullable Fitting> all, int slot) {
		return all == null || slot >= all.size() ? null : all.get(slot);
	}

	private void fit(Orders orders, Works.Place place, @Nullable Fitting was, @Nullable Fitting now, boolean fresh) {
		if (was instanceof Course && place.equals(steering) && (fresh || !(now instanceof Course))) {
			unfit(orders, place);
			steering = null;
		}
		if (now instanceof Course course) {
			if (!course.equals(helms.get(place))) {
				helms.remove(place);
				helms.put(place, course);
			}
			now = null;
		} else {
			helms.remove(place);
		}
		if (now != null && !now.idle()) {
			if (fresh || !now.equals(was)) {
				now.fit(orders, ship.id, cell(place), place.slot(), gravity);
			}
		} else if (was != null && !(was instanceof Course) && !was.idle()) {
			unfit(orders, place);
		}
	}

	/** Корабль слушается одного. Кто из них главный, решает мод, а движку говорят только о нём. */
	private void steer(Orders orders) {
		Map.Entry<Works.Place, Course> last = helms.lastEntry();
		if (last == null) {
			if (steering != null) {
				unfit(orders, steering);
				steering = null;
			}
		} else if (!last.getKey().equals(steering) || !last.getValue().equals(told)) {
			if (steering != null && !last.getKey().equals(steering)) {
				unfit(orders, steering);
			}
			steering = last.getKey();
			told = last.getValue();
			told.fit(orders, ship.id, cell(steering), steering.slot(), gravity);
		}
	}

	private void unfit(Orders orders, Works.Place place) {
		BlockPos cell = cell(place);
		orders.unfit(ship.id, cell.getX(), cell.getY(), cell.getZ(), place.slot());
		work(place, 0);
	}

	private BlockPos cell(Works.Place place) {
		return BlockPos.of(place.cell()).subtract(ship.zero);
	}

	/** Движок сказал, что устройство работает иначе. */
	void worked(Worked now) {
		long cell = ship.zero.offset(now.cellX, now.cellY, now.cellZ).asLong();
		if (places.containsKey(cell)) {
			work(new Works.Place(cell, now.slot), now.force);
		}
	}

	private void work(Works.Place place, float force) {
		if (ship.works().set(place, force)) {
			news.put(place, force);
		}
	}

	/** Что рассказать тем, кто корабль уже видит; {@code null} — нечего. */
	@Nullable WorkPayload news() {
		if (news.isEmpty()) {
			return null;
		}
		WorkPayload all = WorkPayload.of(ship.id, news);
		news.clear();
		return all;
	}
}
