package dev.dragonfly.settings;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ItemLike;
import org.jspecify.annotations.Nullable;

/** Все страницы и настройки, свои и аддонов. Пишется при запуске игры, потом только читается. */
public final class Book {
	private static final Map<Identifier, Page> PAGES = new LinkedHashMap<>();
	private static final Map<Identifier, Entry<?>> ENTRIES = new LinkedHashMap<>();
	private static final Map<String, Store> STORES = new HashMap<>();

	private Book() {
	}

	public static Page open(Identifier id, ItemLike icon) {
		Page page = new Page(id, icon);
		if (PAGES.putIfAbsent(id, page) != null) {
			throw new IllegalStateException("Страница настроек " + id + " уже есть");
		}
		return page;
	}

	static void add(Entry<?> entry) {
		if (ENTRIES.putIfAbsent(entry.id(), entry) != null) {
			throw new IllegalStateException("Настройка " + entry.id() + " уже есть");
		}
	}

	public static Collection<Page> pages() {
		return Collections.unmodifiableCollection(PAGES.values());
	}

	public static @Nullable Entry<?> find(Identifier id) {
		return ENTRIES.get(id);
	}

	/** Те, что у всех на сервере общие: мира и машины. */
	public static Stream<Entry<?>> shared() {
		return ENTRIES.values().stream().filter(entry -> entry.keeper != Keeper.PLAYER);
	}

	/** Файл настроек мода; {@code null} — файла у таких нет: их хранит мир, а на сервере нет игрока. */
	static @Nullable Store store(String mod, Keeper keeper) {
		if (keeper.file == null || keeper == Keeper.PLAYER && FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
			return null;
		}
		return STORES.computeIfAbsent(mod + keeper.file + ".properties", name -> new Store(FabricLoader.getInstance().getConfigDir().resolve(name)));
	}

	/** Дописывает в файлы машины то, чего там ещё нет: администратору сервера без экрана нужно видеть, что вообще можно менять. */
	static void note() {
		STORES.values().forEach(store -> {
			if (ENTRIES.values().stream().filter(entry -> entry.keeper == Keeper.SERVER).map(entry -> entry.note(store)).reduce(false, Boolean::logicalOr)) {
				store.save();
			}
		});
	}
}
