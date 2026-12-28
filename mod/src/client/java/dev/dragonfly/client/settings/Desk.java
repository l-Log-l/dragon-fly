package dev.dragonfly.client.settings;

import dev.dragonfly.net.SettingPayload;
import dev.dragonfly.net.SettingsPayload;
import dev.dragonfly.settings.Book;
import dev.dragonfly.settings.Entry;
import dev.dragonfly.settings.Keeper;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Настройки у игрока: какие назвал ему сервер, что ему можно менять и как о перемене попросить. Всё — в потоке игры.
 *
 * <p>В своём мире сервер идёт тут же, и значения у них общие. В чужом настройки мира и машины — оттуда, а свои дожидаются его в файле.
 */
public final class Desk {
	/** Почему настройку сейчас не сменить. */
	public enum Lock {
		/** Можно. */
		OPEN,
		/** На этом сервере нужны права. */
		RIGHTS,
		/** Она принадлежит миру, а игрок ещё в меню. */
		MENU,
		/** Сервер о ней не знает: там другая сборка мода или его нет совсем. */
		ABSENT
	}

	/** Настройки, о которых сервер рассказал. */
	private static final Set<Identifier> TOLD = new HashSet<>();
	/** Что игрок уже выбрал, а сервер ещё не подтвердил: на экране стоит оно, а не то, что было. */
	private static final Map<Identifier, Object> WANTED = new HashMap<>();

	private Desk() {
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(SettingsPayload.TYPE, (payload, context) -> payload.values().forEach((id, text) -> {
			Entry<?> entry = Book.find(id);
			// чего у нас нет, того и не показать: у сервера аддоны свои
			if (entry != null && entry.keeper != Keeper.PLAYER) {
				TOLD.add(id);
				WANTED.remove(id);
				if (!context.client().hasSingleplayerServer()) {
					entry.arrive(text);
				}
			}
		}));
		ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> client.execute(() -> {
			TOLD.clear();
			WANTED.clear();
			if (!client.hasSingleplayerServer()) {
				Book.shared().forEach(Entry::leave);
			}
		}));
	}

	public static Lock lock(Entry<?> entry) {
		Minecraft client = Minecraft.getInstance();
		if (entry.keeper.needs == null) {
			return Lock.OPEN;
		}
		if (client.player == null) {
			return entry.keeper == Keeper.WORLD ? Lock.MENU : Lock.OPEN;
		}
		if (!TOLD.contains(entry.id())) {
			return Lock.ABSENT;
		}
		return client.hasSingleplayerServer() || client.player.permissions().hasPermission(entry.keeper.needs) ? Lock.OPEN : Lock.RIGHTS;
	}

	/** Что сказать об этом сразу на всю страницу; {@code null} — нечего. */
	public static @Nullable Component note(Entry<?> entry) {
		Lock lock = lock(entry);
		return lock == Lock.OPEN ? null : Component.translatable("screen.dragonfly.note." + lock.name().toLowerCase(Locale.ROOT));
	}

	/** То же словами, для подсказки; {@code null} — менять можно. */
	public static @Nullable Component why(Entry<?> entry) {
		Lock lock = lock(entry);
		return lock == Lock.OPEN ? null : Component.translatable("screen.dragonfly.locked." + lock.name().toLowerCase(Locale.ROOT));
	}

	/** Что показывать. */
	@SuppressWarnings("unchecked")
	public static <T> T shown(Entry<T> entry) {
		return (T) WANTED.getOrDefault(entry.id(), entry.get());
	}

	/** Ползунок ещё тянут. Своё видно и слышно сразу, а в файл ляжет, когда отпустят; общее подождёт. {@code false} — ждать. */
	public static <T> boolean feel(Entry<T> entry, T value) {
		if (entry.keeper != Keeper.PLAYER) {
			return false;
		}
		entry.feel(value);
		return true;
	}

	/** Игрок выбрал. Своё действует сразу, а о том, что общее для всех, решает сервер. */
	public static <T> void choose(Entry<T> entry, T value) {
		if (lock(entry) != Lock.OPEN) {
			return;
		}
		if (entry.keeper == Keeper.PLAYER || Minecraft.getInstance().player == null) {
			entry.choose(value);
		} else if (!shown(entry).equals(value)) {
			WANTED.put(entry.id(), value);
			ClientPlayNetworking.send(new SettingPayload(entry.id(), entry.kind.write(value)));
		}
	}
}
