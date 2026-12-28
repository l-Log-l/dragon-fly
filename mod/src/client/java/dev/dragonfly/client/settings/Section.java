package dev.dragonfly.client.settings;

import dev.dragonfly.client.ore.OreScroll;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Раздел экрана: страница настроек или окно администратора. */
interface Section {
	Identifier id();

	Component title();

	ItemStack icon();

	/** Под какой надписью он стоит в левом столбце. */
	Component group();

	/** Строки, сверху вниз. Зовётся, когда раздел открыли или окно стало другим. */
	List<OreScroll.Row> rows(SettingsScreen screen);

	/** Замирает ли свой мир, пока раздел открыт. */
	default boolean still() {
		return true;
	}

	/** Раз в тик, пока открыт; {@code true} — строки стали другой высоты. */
	default boolean tick() {
		return false;
	}
}
