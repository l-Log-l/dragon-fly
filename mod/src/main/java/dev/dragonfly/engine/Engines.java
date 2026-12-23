package dev.dragonfly.engine;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.CRC32C;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Какой движок сейчас работает и как его заменить.
 *
 * <p>Библиотека всегда открывается из копии: иначе Windows не дала бы пересобрать её, пока идёт игра. После замены миры переезжают
 * сами, каждый в своём потоке ({@link EngineWorld#follow}), и старый движок закрывается с последним из них.
 */
public final class Engines {
	static final Logger LOG = LoggerFactory.getLogger("dragonfly/engine");

	/** Исходники движка: при разработке библиотеки берутся отсюда и здесь же пересобираются. */
	private static final @Nullable Path SOURCE = System.getProperty("dragonfly.engine") == null ? null : Path.of(System.getProperty("dragonfly.engine"));

	private static final Map<Engine, Integer> TENANTS = new HashMap<>();
	private static Path copies = Path.of("dragonfly");
	private static @Nullable Engine current;

	private Engines() {
	}

	/** Грузит загрузчик и движок. */
	public static synchronized void start(Path folder) {
		if (current != null) {
			return;
		}
		copies = folder.toAbsolutePath();
		clean();
		System.load(place("dragonfly_loader").toString());
		current = Engine.open(place("dragonfly_engine"));
		TENANTS.put(current, 0);
		LOG.info("Движок {}", current.about());
	}

	/** Какой движок работает: версия, вид сборки, файл. */
	public static String about() {
		Engine engine = current();
		return "Движок " + engine.about() + ", " + engine.library().getFileName();
	}

	static synchronized Engine current() {
		if (current == null) {
			throw new IllegalStateException("Движок ещё не запущен");
		}
		return current;
	}

	static synchronized Engine enter() {
		TENANTS.merge(current(), 1, Integer::sum);
		return current();
	}

	static synchronized void leave(Engine engine) {
		if (TENANTS.merge(engine, -1, Integer::sum) == 0 && engine != current) {
			TENANTS.remove(engine);
			engine.close();
		}
	}

	/** Меняет движок на свежую копию его файла. Файл не подошёл — исключение, работает прежний. */
	public static synchronized String reload() {
		return replace(place("dragonfly_engine"));
	}

	/** То же с библиотекой из другого файла. */
	static String replaceWith(Path library) {
		return replace(copy(library));
	}

	private static synchronized String replace(Path library) {
		Engine old = current();
		if (library.equals(old.library())) {
			return "Движок тот же самый: " + old.about();
		}
		Engine next = Engine.open(library);
		TENANTS.put(next, 0);
		current = next;
		if (TENANTS.get(old) == 0) {
			TENANTS.remove(old);
			old.close();
		}
		LOG.info("Движок заменён: {}", next.about());
		return "Движок заменён: " + next.about();
	}

	public static boolean canBuild() {
		return SOURCE != null;
	}

	/** Собирает движок из исходников и меняет его. Зовётся не из игрового потока: сборка занимает секунды. */
	public static String rebuild(Consumer<String> line) throws IOException, InterruptedException {
		if (SOURCE == null) {
			throw new EngineException("Исходников движка нет: игра запущена без -Ddragonfly.engine");
		}
		ProcessBuilder cargo = new ProcessBuilder("cargo", "build", "--profile", "live", "-p", "bridge", "--color", "never", "--message-format", "short");
		cargo.directory(SOURCE.toFile()).redirectErrorStream(true);
		cargo.environment().put("CARGO_HOME", SOURCE.resolve(".cache/cargo").toString());
		cargo.environment().put("CARGO_TARGET_DIR", SOURCE.resolve("target").toString());
		Process process = cargo.start();
		process.getOutputStream().close();
		try (Stream<String> lines = process.inputReader(StandardCharsets.UTF_8).lines()) {
			lines.forEach(line);
		}
		if (process.waitFor() != 0) {
			throw new EngineException("Движок не собрался, работает прежний");
		}
		return replaceWith(SOURCE.resolve("target/live").resolve(System.mapLibraryName("dragonfly_engine")));
	}

	/** Копия библиотеки, которую можно открывать. */
	private static Path place(String name) {
		String file = System.mapLibraryName(name);
		if (SOURCE != null) {
			return copy(SOURCE.resolve("target/release").resolve(file));
		}
		String inside = "/natives/" + platform() + "/" + file;
		try (InputStream library = Engines.class.getResourceAsStream(inside)) {
			if (library == null) {
				throw new EngineException("Движка для этой системы в моде нет: " + inside);
			}
			return copy(file, library.readAllBytes());
		} catch (IOException e) {
			throw new EngineException("Не прочитать " + inside, e);
		}
	}

	private static Path copy(Path library) {
		try {
			return copy(library.getFileName().toString(), Files.readAllBytes(library));
		} catch (IOException e) {
			throw new EngineException("Не прочитать " + library, e);
		}
	}

	/** Имя копии зависит от содержимого, поэтому занятый файл никогда не перезаписывается. */
	private static Path copy(String name, byte[] library) throws IOException {
		CRC32C sum = new CRC32C();
		sum.update(library);
		Path copy = copies.resolve(HexFormat.of().toHexDigits((int) sum.getValue()) + "-" + name);
		if (!Files.exists(copy) || Files.size(copy) != library.length) {
			Files.createDirectories(copies);
			Files.write(copy, library);
		}
		return copy;
	}

	/** Убирает копии прошлых запусков; занятые другой игрой останутся. */
	private static void clean() {
		if (!Files.isDirectory(copies)) {
			return;
		}
		List<Path> old;
		try (Stream<Path> files = Files.list(copies)) {
			old = files.filter(file -> file.getFileName().toString().matches("[0-9a-f]{8}-.*dragonfly_(engine|loader).*")).toList();
		} catch (IOException e) {
			return;
		}
		for (Path file : old) {
			try {
				Files.delete(file);
			} catch (IOException busy) {
				LOG.debug("{} занят", file);
			}
		}
	}

	private static String platform() {
		String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
		String system = os.startsWith("windows") ? "windows" : os.startsWith("mac") ? "macos" : "linux";
		String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
		return system + "-" + (arch.equals("aarch64") || arch.equals("arm64") ? "arm64" : "amd64");
	}
}
