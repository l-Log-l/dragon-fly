package dev.dragonfly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.api.ConstructEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Ошибка одного мода остаётся его ошибкой: ни сервер, ни другие моды от неё не страдают. */
class FaultsTest {
	/** Упал один — остальных всё равно позвали. Собранный под прошлую сборку мод падает не исключением, а ошибкой связывания: и это не беда. */
	@Test
	void one_bad_listener_does_not_stop_the_rest() {
		List<String> heard = new ArrayList<>();
		Runnable[] listeners = {() -> heard.add("первый"), () -> {
			throw new IllegalStateException("нарочно");
		}, () -> {
			throw new NoSuchMethodError("нарочно");
		}, () -> heard.add("последний")};
		assertFalse(Faults.each(listeners, Runnable::run));
		assertEquals(List.of("первый", "последний"), heard);
		assertTrue(Faults.each(new Runnable[] {listeners[0]}, Runnable::run));
	}

	/** Спросили разрешения, а мод упал: значит, нельзя. */
	@Test
	void who_failed_is_against() {
		Predicate<String> yes = word -> true, no = word -> false, broken = word -> {
			throw new IllegalStateException("нарочно");
		};
		assertTrue(Faults.all(listeners(yes, yes), one -> one.test("")));
		assertFalse(Faults.all(listeners(yes, no), one -> one.test("")));
		assertFalse(Faults.all(listeners(broken, yes), one -> one.test("")));
	}

	@SafeVarargs
	private static Predicate<String>[] listeners(Predicate<String>... all) {
		return all;
	}

	/** Единственного слушателя Fabric умеет звать напрямую, и тогда защита его бы не увидела. */
	@Test
	void a_lone_listener_is_guarded_too() {
		List<String> heard = new ArrayList<>();
		ConstructEvents.TICK.invoker().tick(null);
		ConstructEvents.TICK.register(construct -> {
			heard.add("позван");
			throw new IllegalStateException("нарочно");
		});
		ConstructEvents.TICK.invoker().tick(null);
		assertEquals(List.of("позван"), heard);
	}

	/** Пока удары никому не нужны, их незачем и описывать. */
	@Test
	void nobody_listens_to_blows_until_asked() {
		assertEquals(Faults.HUSH, ConstructEvents.HIT.invoker());
	}
}
