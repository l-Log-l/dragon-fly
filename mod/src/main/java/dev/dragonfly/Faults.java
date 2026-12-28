package dev.dragonfly;

import dev.dragonfly.api.ConstructEvents;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Чужие ошибки: обработчик события упал — в журнал идёт имя его мода, а остальные и сервер работают дальше. */
public final class Faults {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/api");
	/** Об одном и том же обработчике пишут не чаще, мс: он может падать каждый тик. */
	private static final long PAUSE = 60_000;
	private static final Map<Class<?>, Long> TOLD = new ConcurrentHashMap<>();

	/** Об ударах некому рассказывать: тогда и описывать их незачем. */
	public static final ConstructEvents.Knocked HUSH = hit -> {
	};

	private Faults() {
	}

	/** Зовёт каждого. {@code false} — кто-то не справился. */
	public static <T> boolean each(T[] listeners, Consumer<T> call) {
		boolean fine = true;
		for (T listener : listeners) {
			fine &= call(listener, () -> call.accept(listener));
		}
		return fine;
	}

	/** Делает то, за что в ответе {@code whose}. {@code false} — он не справился. */
	public static boolean call(Object whose, Runnable work) {
		try {
			work.run();
			return true;
		} catch (RuntimeException | LinkageError fault) {
			tell(whose, fault);
			return false;
		}
	}

	/** Согласны ли все. Кто не справился, тот против. */
	public static <T> boolean all(T[] listeners, Predicate<T> call) {
		for (T listener : listeners) {
			try {
				if (!call.test(listener)) {
					return false;
				}
			} catch (RuntimeException | LinkageError fault) {
				tell(listener, fault);
				return false;
			}
		}
		return true;
	}

	private static void tell(Object listener, Throwable fault) {
		long now = System.currentTimeMillis();
		Long last = TOLD.get(listener.getClass());
		if (last == null || now - last > PAUSE) {
			TOLD.put(listener.getClass(), now);
			LOG.error("Ошибка в моде {}", owner(listener.getClass()), fault);
		}
	}

	/** Чей это класс: имя мода, из файла которого он взят, а если не вышло — сам класс. */
	private static String owner(Class<?> type) {
		CodeSource source = type.getProtectionDomain().getCodeSource();
		if (source != null && source.getLocation() != null) {
			try {
				Path from = Path.of(source.getLocation().toURI());
				for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
					if (mod.getOrigin().getKind() == ModOrigin.Kind.PATH && mod.getOrigin().getPaths().contains(from)) {
						return mod.getMetadata().getName() + " (" + type.getName() + ")";
					}
				}
			} catch (URISyntaxException | IllegalArgumentException | java.nio.file.FileSystemNotFoundException strange) {
				// не файл: останется имя класса
			}
		}
		return type.getName();
	}
}
