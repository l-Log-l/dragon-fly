package dev.dragonfly.settings;

import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.Permissions;
import org.jspecify.annotations.Nullable;

/** Кто хранит настройку. От этого зависит, где она лежит и кому её менять. */
public enum Keeper {
	/** Игрок, у себя. */
	PLAYER("", null),
	/** Мир, правилом игры. */
	WORLD(null, Permissions.COMMANDS_GAMEMASTER),
	/** Машина, на которой идёт мир. */
	SERVER("-server", Permissions.COMMANDS_ADMIN);

	/** Чем кончается имя файла; {@code null} — файла нет. */
	final @Nullable String file;
	/** Что должен уметь тот, кто её меняет; {@code null} — может каждый. */
	public final @Nullable Permission needs;

	Keeper(@Nullable String file, @Nullable Permission needs) {
		this.file = file;
		this.needs = needs;
	}
}
