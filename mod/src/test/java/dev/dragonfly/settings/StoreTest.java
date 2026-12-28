package dev.dragonfly.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Файл настроек правят и мод, и человек, и ни один не должен портить написанное другим. */
class StoreTest {
	@TempDir
	private Path folder;

	private Path file(String text) throws IOException {
		return Files.writeString(folder.resolve("mod.properties"), text);
	}

	/** Меняется только своя строка: пояснения человека, порядок и настройки другой сборки остаются. */
	@Test
	void only_its_own_line_changes() throws IOException {
		Path file = file("# мой сервер\nold_mod_setting = 5\n\n  volume = 0.5\n#volume=0.9\ndust=1\n");
		Store store = new Store(file);
		assertEquals("0.5", store.get("volume"));
		store.set("volume", "0.25", List.of("не пригодится"));
		store.save();
		assertEquals("# мой сервер\nold_mod_setting = 5\n\nvolume=0.25\n#volume=0.9\ndust=1\n", Files.readString(file));
	}

	/** Новая строка приходит с пояснением и отделена от прежних. */
	@Test
	void a_new_line_is_explained() throws IOException {
		Path file = file("dust=1\n");
		Store store = new Store(file);
		assertNull(store.get("echo"));
		store.set("echo", "false", List.of("Эхо", "true, false (true)"));
		store.save();
		assertEquals("dust=1\n\n# Эхо\n# true, false (true)\necho=false\n", Files.readString(file));
		assertEquals("false", new Store(file).get("echo"));
	}

	/** Блокнот Windows: метка порядка байтов, возврат каретки, а то и прежняя кодировка. Значения читаются всё равно. */
	@Test
	void what_an_editor_leaves_behind_does_not_matter() throws IOException {
		assertEquals("0.5", new Store(file("\uFEFFvolume=0.5\r\nsparks=false\r\n")).get("volume"));
		Path file = Files.write(folder.resolve("old.properties"), "# громкость\r\nvolume=0.5\r\n".getBytes(Charset.forName("windows-1251")));
		assertEquals("0.5", new Store(file).get("volume"));
	}

	/** Файла нет, и папки тоже: появятся с первой же переменой, а лишнего рядом не останется. */
	@Test
	void nothing_yet_is_fine() throws IOException {
		Path file = folder.resolve("config/new/mod.properties");
		Store store = new Store(file);
		assertNull(store.get("volume"));
		assertFalse(Files.exists(file));
		store.set("volume", "1", List.of());
		store.save();
		assertEquals("volume=1\n", Files.readString(file));
		try (var all = Files.list(file.getParent())) {
			assertEquals(1, all.count());
		}
	}
}
