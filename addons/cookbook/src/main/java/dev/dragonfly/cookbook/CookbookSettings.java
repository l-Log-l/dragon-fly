package dev.dragonfly.cookbook;

import dev.dragonfly.api.settings.Setting;
import dev.dragonfly.api.settings.SettingsPage;
import net.minecraft.world.item.Items;

/** Рецепт: своя страница в настройках. */
//region settings
public final class CookbookSettings {
	private static final SettingsPage PAGE = SettingsPage.create(Cookbook.id("cookbook"), Items.KNOWLEDGE_BOOK);
	/** У каждого игрока своя: видеть ли имена кораблей. */
	public static final Setting<Boolean> NAMES = PAGE.player().toggle("names", true);
	/** Одна на мир: чужие корабли не трогать. */
	public static final Setting<Boolean> OWNERS = PAGE.world().toggle("owners", false);
	/** Тоже на мир: как сильно взрывается метеорит. */
	public static final Setting<Integer> METEOR = PAGE.world().number("meteor", 4, 0, 10);

	private CookbookSettings() {
	}

	/** Зовут из onInitialize: позже реестры закрыты. */
	public static void init() {
	}
}
//endregion
