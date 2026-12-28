package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.DragonFly;
import dev.dragonfly.Tuning;
import dev.dragonfly.client.settings.SettingsScreen;
import dev.dragonfly.client.ui.Button;
import dev.dragonfly.client.ui.Choice;
import dev.dragonfly.client.ui.Hint;
import dev.dragonfly.client.ui.Rope;
import dev.dragonfly.client.ui.Switch;
import dev.dragonfly.client.ui.Value;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.TestInput;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Экран настроек: из меню и из мира, в окнах разной величины, с правами и без. Щёлкают по нему настоящей мышью. */
public class MenuClientTest implements FabricClientGameTest {
	private static final int LEFT = 0, ENTER = 257, ESCAPE = 256, TAB = 258, RIGHT_ARROW = 262;

	private ClientGameTestContext context;
	private TestInput input;

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!Chosen.has("menu")) {
			return;
		}
		this.context = context;
		input = context.getInput();
		title();
		typed();
		russian();
		small();
		try (TestSingleplayerContext game = context.worldBuilder().create(); Hush ignored = new Hush(context, game.getServer())) {
			input.resizeWindow(1920, 1080);
			own(game);
		}
		small();
		try (TestDedicatedServerContext game = context.worldBuilder().createServer()) {
			guest(game);
		}
	}

	/** Мир загружают в маленьком окне: сервер здесь ждёт каждый кадр, и при кадре дольше 50 мс на чанки у него не остаётся времени вовсе. */
	private void small() {
		input.resizeWindow(640, 480);
	}

	/** В главном меню: своё меняется, а то, что хранит мир, — под замком. */
	private void title() {
		int[][] sizes = {{1920, 1080}, {1280, 720}, {854, 480}, {640, 480}, {2560, 1080}};
		for (int[] size : sizes) {
			input.resizeWindow(size[0], size[1]);
			context.waitTicks(2);
			open("effects");
			context.takeScreenshot("menu-1-title-" + size[0]);
			open("world");
			context.takeScreenshot("menu-2-world-" + size[0]);
			close();
		}
		input.resizeWindow(1920, 1080);
		context.setScreen(() -> new OptionsScreen(new TitleScreen(), Minecraft.getInstance().options));
		context.waitTicks(2);
		context.takeScreenshot("menu-3-options");
		context.clickScreenButton("screen.dragonfly.options");
		context.waitForScreen(SettingsScreen.class);
		context.setScreen(() -> new SoundOptionsScreen(new TitleScreen(), Minecraft.getInstance().options));
		context.waitTicks(2);
		context.takeScreenshot("menu-4-sounds");

		// переключатель и ползунок: действует сразу, ложится в файл, возвращается к обычному
		open("effects");
		check(Tuning.ECHO.get(), "эхо должно быть включено");
		click("setting.dragonfly.echo", Switch.class);
		check(!Tuning.ECHO.get(), "переключатель не сработал");
		check(file().contains("echo=false"), "эхо не записалось:\n%s", file());
		AbstractWidget volume = find("setting.dragonfly.volume", Rope.class);
		point(volume, 0.3, 0.5);
		input.holdMouse(LEFT);
		context.waitTicks(1);
		double dragged = Tuning.VOLUME.get();
		check(dragged > 0.2 && dragged < 0.4, "громкость %.2f, а потянули к 0,3", dragged);
		check(!file().contains("volume=0.3"), "громкость записалась, пока ползунок ещё тянут");
		point(volume, 0.6, 0.5);
		context.waitTicks(1);
		input.releaseMouse(LEFT);
		context.waitTicks(1);
		check(Math.abs(Tuning.VOLUME.get() - 0.6) < 0.05, "громкость %.2f, а потянули к 0,6", Tuning.VOLUME.get());
		check(file().contains("volume=" + Tuning.VOLUME.get()), "громкость не записалась:\n%s", file());
		tasted(volume);
		context.waitTicks(4);
		context.takeScreenshot("menu-5-changed");
	}

	/** Громкость выбирают на слух: отпустил ползунок — и слышен удар, а при нуле тихо. Мира вокруг ещё нет. */
	private void tasted(AbstractWidget volume) {
		try (Ear ear = new Ear(context)) {
			point(volume, 0, 0.5);
			input.pressMouse(LEFT);
			context.waitTicks(40);
			check(Tuning.VOLUME.get() == 0 && ear.sounds.isEmpty(), "громкость %.2f, а слышно %s", Tuning.VOLUME.get(), ear.sounds);
			point(volume, 0.6, 0.5);
			input.pressMouse(LEFT);
			context.waitFor(client -> !ear.named("stone.hit").isEmpty(), 400);
			click("setting.dragonfly.echo", Switch.class);
			context.waitFor(client -> ear.named("stone.hit").size() == 2, 400);
			Ear.Sound field = ear.named("stone.hit").getFirst(), cave = ear.named("stone.hit").getLast();
			check(cave.data().length > field.data().length * 3 / 2, "в пещере удар звучит %d отсчётов, а в поле %d", cave.data().length, field.data().length);
			click("setting.dragonfly.echo", Switch.class);
		}
	}

	/** Точное число вписывают руками: Enter и щелчок мимо принимают его, Esc — отменяет. Потом всё разом возвращают к обычному. */
	private void typed() {
		click("setting.dragonfly.dust", Value.class);
		context.takeScreenshot("menu-5-typed");
		input.typeChars("35");
		input.pressKey(ENTER);
		context.waitTicks(2);
		check(Tuning.DUST.get() == 0.35, "вписали 35, а пыли %.2f", Tuning.DUST.get());
		click("setting.dragonfly.dust", Value.class);
		input.typeChars("70");
		input.pressKey(ESCAPE);
		context.waitTicks(2);
		check(context.computeOnClient(client -> client.screen instanceof SettingsScreen), "Esc закрыл весь экран, а не ввод");
		check(Tuning.DUST.get() == 0.35, "отменили, а пыли %.2f", Tuning.DUST.get());
		click("setting.dragonfly.dust", Value.class);
		input.typeChars("80 %");
		point(find("setting.dragonfly.shake", Rope.class), 0.5, 0.5);
		input.pressMouse(LEFT);
		context.waitTicks(2);
		check(Tuning.DUST.get() == 0.8, "щёлкнули мимо, а пыли %.2f", Tuning.DUST.get());
		check(Math.abs(Tuning.SHAKE.get() - 0.5) < 0.03, "тот же щелчок ползунка не тронул: тряска %.2f", Tuning.SHAKE.get());

		// с клавиатуры: Tab ведёт дальше, стрелка двигает ползунок
		double shake = Tuning.SHAKE.get();
		input.pressKey(RIGHT_ARROW);
		context.waitTicks(1);
		check(Tuning.SHAKE.get() > shake, "стрелка не двигает ползунок: %.2f", Tuning.SHAKE.get());
		input.pressKey(TAB);
		context.waitTicks(4);
		context.takeScreenshot("menu-5-keys");

		AbstractWidget renew = reach("screen.dragonfly.renew", Button.class);
		press(renew);
		context.waitTicks(4);
		context.takeScreenshot("menu-5-renew");
		check(Tuning.DUST.get() == 0.8, "вернулось с первого нажатия");
		press(renew);
		check(Tuning.DUST.get() == 1 && Tuning.ECHO.get() && Tuning.VOLUME.get() == 1 && Tuning.SHAKE.get() == 1, "обычные не вернулись:\n%s", file());
		check(file().contains("dust=1.0") && file().contains("echo=true"), "обычные не легли в файл:\n%s", file());
		close();
	}

	/** Дальше — по-русски: слова длиннее, и буквы другие. */
	private void russian() {
		context.runOnClient(client -> {
			client.getLanguageManager().setSelected("ru_ru");
			client.options.languageCode = "ru_ru";
			client.reloadResourcePacks();
		});
		context.waitTick();
		context.waitFor(client -> client.getOverlay() == null, 1200);
		for (int[] size : new int[][] {{640, 480}, {1920, 1080}}) {
			input.resizeWindow(size[0], size[1]);
			context.waitTicks(2);
			for (String section : new String[] {"effects", "world", "speed"}) {
				open(section);
				context.takeScreenshot("menu-5-russian-" + size[0] + "-" + section);
			}
		}
		close();
	}

	private void own(TestSingleplayerContext game) {
		context.waitTicks(20);
		Drawn.await(context);
		input.pressKey(options -> options.keyChat);
		context.waitTicks(1);
		input.typeChars("/dragonfly");
		context.waitTicks(1);
		input.pressKey(257);
		context.waitForScreen(SettingsScreen.class);
		context.waitTicks(3);
		context.takeScreenshot("menu-6-own");
		open("world");
		context.waitTicks(3);
		click("gamerule.dragonfly.constructs_move", Switch.class);
		context.waitTicks(5);
		context.takeScreenshot("menu-7-own-world");
		check(!Tuning.MOVE.get(), "правило игры не сменилось, пока мир на паузе");
		click("gamerule.dragonfly.constructs_move", Switch.class);
		context.waitTicks(5);
		check(Tuning.MOVE.get(), "правило игры не вернулось");
		AbstractWidget builders = reach("gamerule.dragonfly.construct_builders", Choice.class);
		point(builders, 0.75, 0.5);
		input.pressMouse(LEFT);
		context.waitTicks(5);
		context.takeScreenshot("menu-7-own-builders");
		check(Tuning.BUILDERS.get() == Tuning.Who.OPERATORS, "«кто строит» не сменилось");
		point(builders, 0.25, 0.5);
		input.pressMouse(LEFT);
		context.waitTicks(5);
		check(Tuning.BUILDERS.get() == Tuning.Who.EVERYONE, "«кто строит» не вернулось");
		open("speed");
		context.waitTicks(3);
		context.takeScreenshot("menu-8-own-speed");
		close();
	}

	/** Гость на чужом сервере: общие настройки видит, сменить не может, а почему — говорит подсказка. */
	private void guest(TestDedicatedServerContext game) {
		try (var ignored = game.connect()) {
			input.resizeWindow(1920, 1080);
			context.waitTicks(20);
			open("world");
			context.waitTicks(3);
			AbstractWidget move = reach("gamerule.dragonfly.constructs_move", Switch.class);
			point(move, 0.5, 0.5);
			context.waitTicks(2);
			check(!context.computeOnClient(client -> Hint.shown()), "подсказка всплыла сразу");
			context.waitTicks(12);
			check(context.computeOnClient(client -> Hint.shown()), "подсказки у запертой настройки нет");
			context.takeScreenshot("menu-9-guest");
			click("gamerule.dragonfly.constructs_move", Switch.class);
			context.waitTicks(3);
			check(Tuning.MOVE.get(), "гость сменил правило игры");
			close();
		}
	}

	private String file() {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("dragonfly.properties");
		try {
			return Files.exists(file) ? Files.readString(file) : "";
		} catch (java.io.IOException refused) {
			throw new java.io.UncheckedIOException(refused);
		}
	}

	private void open(String section) {
		input.setCursorPos(0, 0);
		context.setScreen(() -> new SettingsScreen(null, DragonFly.id(section)));
		context.waitTicks(2);
	}

	private void close() {
		context.setScreen(() -> null);
		context.waitTicks(1);
	}

	private void click(String key, Class<? extends AbstractWidget> kind) {
		press(find(key, kind));
	}

	private void press(AbstractWidget widget) {
		point(widget, 0.5, 0.5);
		input.pressMouse(LEFT);
		context.waitTicks(2);
	}

	/** Находит и докручивает до него колесом: раздел открывается там, где его оставили. */
	private AbstractWidget reach(String key, Class<? extends AbstractWidget> kind) {
		AbstractWidget widget = find(key, kind);
		int[] middle = context.computeOnClient(client -> new int[] {client.getWindow().getScreenWidth() / 2, client.getWindow().getScreenHeight() / 2});
		input.setCursorPos(middle[0], middle[1]);
		for (int i = 0; i < 40; i++) {
			int way = context.computeOnClient(client -> widget.getY() < 40 ? 1 : widget.getY() + widget.getHeight() + 6 > client.screen.height ? -1 : 0);
			if (way == 0) {
				return widget;
			}
			input.scroll(way);
			context.waitTicks(8);
		}
		throw new AssertionError("до «" + key + "» не докрутить");
	}

	/** Мышь — сюда, в долях кнопки. */
	private void point(AbstractWidget widget, double x, double y) {
		int scale = context.computeOnClient(client -> client.getWindow().getGuiScale());
		input.setCursorPos((widget.getX() + widget.getWidth() * x) * scale, (widget.getY() + widget.getHeight() * y) * scale);
		context.waitTick();
	}

	private AbstractWidget find(String key, Class<? extends AbstractWidget> kind) {
		Component name = Component.translatable(key);
		return context.computeOnClient(client -> Objects.requireNonNull(find(client.screen, name, kind), "на экране нет «" + key + "»"));
	}

	private static @Nullable AbstractWidget find(ContainerEventHandler in, Component name, Class<? extends AbstractWidget> kind) {
		for (GuiEventListener child : in.children()) {
			if (kind.isInstance(child) && ((AbstractWidget) child).getMessage().getString().equals(name.getString())) {
				return (AbstractWidget) child;
			}
			AbstractWidget inside = child instanceof ContainerEventHandler more ? find(more, name, kind) : null;
			if (inside != null) {
				return inside;
			}
		}
		return null;
	}
}
