package dev.dragonfly.settings;

import dev.dragonfly.api.settings.Setting;
import dev.dragonfly.api.settings.SettingsPage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.fabricmc.fabric.api.gamerule.v1.CustomGameRuleCategory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.gamerules.GameRule;
import org.jspecify.annotations.Nullable;

/** Страница настроек: всё, что на ней описано, по порядку. */
public final class Page implements SettingsPage {
	/** Строка страницы. */
	public sealed interface Row permits Heading, Entry {
	}

	public record Heading(String key) implements Row {
		public Component title() {
			return Component.translatable(key);
		}
	}

	public final Identifier id;
	/** Как зовётся мод, чья она. */
	public final String mod;
	public final ItemLike icon;
	private final List<Row> rows = new ArrayList<>();
	/** Под этим заголовком стоят её правила на экране правил игры, среди чужих. */
	private final CustomGameRuleCategory category;

	Page(Identifier id, ItemLike icon) {
		this.id = id;
		this.icon = icon;
		mod = FabricLoader.getInstance().getModContainer(id.getNamespace()).map(container -> container.getMetadata().getName()).orElse(id.getNamespace());
		category = new CustomGameRuleCategory(id, Component.literal(mod + ": ").append(title()).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));
	}

	private String key() {
		return Util.makeDescriptionId("settings", id);
	}

	public Component title() {
		return Component.translatable(key());
	}

	/** {@code null} — пояснять нечего. */
	public @Nullable Component about() {
		String about = key() + ".description";
		return Language.getInstance().has(about) ? Component.translatable(about) : null;
	}

	public List<Row> rows() {
		return Collections.unmodifiableList(rows);
	}

	@Override
	public Shelf player() {
		return new Drawer(this, Keeper.PLAYER);
	}

	@Override
	public Shelf world() {
		return new Drawer(this, Keeper.WORLD);
	}

	@Override
	public Shelf server() {
		return new Drawer(this, Keeper.SERVER);
	}

	@Override
	public SettingsPage heading(String name) {
		rows.add(new Heading(key() + "." + name));
		return this;
	}

	private <T> Setting<T> add(Keeper keeper, String name, Kind<T> kind, T usual) {
		if (!kind.fit(usual).equals(usual)) {
			throw new IllegalArgumentException("Настройка " + name + ": обычное значение " + usual + " не из " + kind.range());
		}
		Identifier at = id.withPath(name);
		Entry<T> entry = new Entry<>(at, keeper, kind, usual, keeper == Keeper.WORLD ? rule(kind.rule(usual), at) : null, Book.store(at.getNamespace(), keeper));
		if (entry.rule != null) {
			GameRuleEvents.changeCallback(entry.rule).register((now, server) -> {
				entry.arrive(now);
				Clerk.tell(server, entry);
			});
		}
		Book.add(entry);
		rows.add(entry);
		return entry;
	}

	private <T> GameRule<T> rule(GameRuleBuilder<T> builder, Identifier at) {
		return builder.category(category).buildAndRegister(at);
	}

	private record Drawer(Page page, Keeper keeper) implements Shelf {
		@Override
		public Setting<Boolean> toggle(String name, boolean usual) {
			return page.add(keeper, name, new Kind.Toggle(), usual);
		}

		@Override
		public Setting<Integer> number(String name, int usual, int least, int most) {
			return page.add(keeper, name, new Kind.Number(least, most), usual);
		}

		@Override
		public Setting<Double> part(String name, double usual) {
			return page.add(keeper, name, new Kind.Part(), usual);
		}

		@Override
		public <E extends Enum<E>> Setting<E> choice(String name, E usual) {
			return page.add(keeper, name, new Kind.Choice<>(usual.getDeclaringClass()), usual);
		}
	}
}
