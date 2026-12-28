package dev.dragonfly;

import dev.dragonfly.api.settings.Setting;
import dev.dragonfly.api.settings.SettingsPage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;

/** Все настройки мода. Описаны они тем же, чем пользуются аддоны, — {@link SettingsPage}. */
public final class Tuning {
	/** Кому можно. */
	public enum Who {
		EVERYONE, OPERATORS
	}

	private static final SettingsPage EFFECTS = SettingsPage.create(DragonFly.id("effects"), Items.NOTE_BLOCK);
	/** Громкость всего, что звучит от самого мода: ударов, обломков, волны, гула грави-пушки. */
	public static final Setting<Double> VOLUME = EFFECTS.heading("sound").player().part("volume", 1);
	/** Отзвук в пещере, ответ дальних склонов и глухой звук за стеной. */
	public static final Setting<Boolean> ECHO = EFFECTS.player().toggle("echo", true);
	/** Как сильно трясёт от ударов; умножается на «Наклон при уроне» самой игры. */
	public static final Setting<Double> SHAKE = EFFECTS.heading("impacts").player().part("shake", 1);
	/** Какая доля задуманной пыли и осколков появится. */
	public static final Setting<Double> DUST = EFFECTS.player().part("dust", 1), CHIPS = EFFECTS.player().part("chips", 1);
	public static final Setting<Boolean> SPARKS = EFFECTS.player().toggle("sparks", true);
	/** Освещают ли конструкции мир, а мир — их, вершина за вершиной. Иначе свет у конструкции один на всю её. */
	public static final Setting<Boolean> SHIP_LIGHT = EFFECTS.heading("picture").player().toggle("ship_light", true);
	private static final @Nullable Setting<Boolean> FLEET = FabricLoader.getInstance().isModLoaded("sodium") ? EFFECTS.player().toggle("fleet", true) : null;

	private static final SettingsPage WORLD = SettingsPage.create(DragonFly.id("world"), Items.GRASS_BLOCK);
	/** Идёт ли у конструкций время. Иначе они висят, где застало, и помнят свою скорость, а игра вокруг идёт. */
	public static final Setting<Boolean> MOVE = WORLD.heading("motion").world().toggle("constructs_move", true);
	/** Тяготение, сотых от настоящего. */
	public static final Setting<Integer> GRAVITY = WORLD.world().number("construct_gravity", 100, 0, 300);
	/** Идёт ли по собранной конструкции волна, а сама она это время ждёт. */
	public static final Setting<Boolean> WAVE = WORLD.world().toggle("assembly_wave", true);
	/** Ломают ли блоки удары конструкций. */
	public static final Setting<Boolean> BREAK_BLOCKS = WORLD.heading("impacts").world().toggle("impacts_break_blocks", true);
	/** Ранят ли удары конструкций. */
	public static final Setting<Boolean> HURT = WORLD.world().toggle("impacts_hurt", true);
	/** Заводятся ли на конструкциях мобы сами, как на земле. */
	public static final Setting<Boolean> MOBS_ABOARD = WORLD.world().toggle("mobs_spawn_aboard", true);
	/** Кому можно собирать, сажать, склеивать и носить конструкции. */
	public static final Setting<Who> BUILDERS = WORLD.heading("limits").world().choice("construct_builders", Who.EVERYONE);
	/** Сколько блоков самое большее спустит киянка. */
	public static final Setting<Integer> MOST_BLOCKS = WORLD.world().number("construct_blocks", 32_768, 1, 1 << 20);
	/** Сколько конструкций можно собрать во всех измерениях вместе; 0 — сколько угодно. */
	public static final Setting<Integer> MOST_CONSTRUCTS = WORLD.world().number("most_constructs", 0, 0, 10_000);

	private static final SettingsPage SPEED = SettingsPage.create(DragonFly.id("speed"), Items.COMPARATOR);
	/** Сколько потоков считают в каждом измерении; 0 — решает движок. Числа от этого не меняются, только скорость. */
	public static final Setting<Integer> THREADS = SPEED.server().number("threads", 0, 0, 64);
	/** К какой доле тика, сотых, шаг должен закончиться: дальше тяжёлые крушения идут в замедлении. */
	public static final Setting<Integer> TICK_SHARE = SPEED.server().number("tick_share", 100, 20, 100);

	private Tuning() {
	}

	/** Вызов описывает настройки, пока реестры ещё открыты. */
	static void init() {
	}

	/** Рисует ли конструкции Sodium, а не сама игра. Без него самого об этом и не спрашивают. */
	public static boolean fleet() {
		return FLEET != null && FLEET.get();
	}
}
