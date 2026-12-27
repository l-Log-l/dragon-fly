package dev.dragonfly.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.dragonfly.construct.Physics;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.EngineException;
import dev.dragonfly.engine.Engines;
import dev.dragonfly.engine.protocol.Head;
import java.io.IOException;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;

/** {@code /dragonengine info | record | reload | reloadbuild}: что делает движок и как сменить его, не выходя из игры. */
public final class EngineCommand {
	/** Сколько последних строк сборки показать, если она не удалась. */
	private static final int LAST = 8;

	private static volatile boolean building;

	private EngineCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("dragonengine").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
				.then(Commands.literal("info").executes(c -> info(c.getSource())))
				.then(Commands.literal("threads")
						.then(Commands.literal("auto").executes(c -> threads(c.getSource(), 0)))
						.then(Commands.argument("count", IntegerArgumentType.integer(1, 64)).executes(c -> threads(c.getSource(), IntegerArgumentType.getInteger(c, "count")))))
				.then(Commands.literal("record").executes(c -> record(c.getSource())))
				.then(Commands.literal("reload").executes(c -> say(c.getSource(), Engines::reload)))
				.then(Commands.literal("reloadbuild").requires(source -> Engines.canBuild()).executes(c -> build(c.getSource()))));
	}

	private static int info(CommandSourceStack source) {
		source.sendSuccess(() -> Component.literal(Engines.about()), false);
		for (ServerLevel level : source.getServer().getAllLevels()) {
			Physics physics = ServerConstructs.of(level).physics();
			if (physics != null) {
				Head head = physics.head();
				source.sendSuccess(() -> Component.translatable("commands.dragonfly.engine.info", level.dimension().identifier().toString(),
						String.format(Locale.ROOT, "%.2f", head.micros / 1000.0), head.threads, head.awake + head.asleep, head.asleep, head.waiting, head.groups,
						head.slowed, Math.round(head.lived * 100), head.contacts, head.unsolved), false);
			}
		}
		return 1;
	}

	/** Выключатель ускорения, чтобы было с чем сравнить: один поток — всё по очереди. */
	private static int threads(CommandSourceStack source, int count) {
		Physics.threads(source.getServer(), count);
		source.sendSuccess(() -> count == 0 ? Component.translatable("commands.dragonfly.engine.threads.auto") : Component.translatable("commands.dragonfly.engine.threads", count), true);
		return 1;
	}

	/**
	 * «Чёрный ящик» измерения. Первый вызов включает его, второй кладёт последние секунды в файл: по нему то, что случилось у игрока,
	 * повторяется у разработчика бит в бит.
	 */
	private static int record(CommandSourceStack source) {
		EngineWorld engine = ServerConstructs.of(source.getLevel()).engine();
		if (engine == null) {
			source.sendFailure(Component.translatable("commands.dragonfly.engine.nothing"));
			return 0;
		}
		if (!engine.records()) {
			engine.record(true);
			source.sendSuccess(() -> Component.translatable("commands.dragonfly.engine.recording"), true);
			return 1;
		}
		Path file = source.getServer().getFile("debug").resolve("dragonfly-" + Util.getFilenameFormattedDateTime() + ".dfr").normalize();
		try {
			Files.createDirectories(file.getParent());
			try (WritableByteChannel to = Files.newByteChannel(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
				to.write(engine.recording());
			}
		} catch (IOException refused) {
			source.sendFailure(Component.literal(refused.toString()));
			return 0;
		}
		engine.record(false);
		source.sendSuccess(() -> Component.translatable("commands.dragonfly.engine.recorded", file.toString()), true);
		return 1;
	}

	private static int say(CommandSourceStack source, Supplier<String> work) {
		try {
			String said = work.get();
			source.sendSuccess(() -> Component.literal(said), true);
			return 1;
		} catch (EngineException refused) {
			source.sendFailure(Component.literal(refused.getMessage()));
			return 0;
		}
	}

	/** Собирает движок в стороне: игра идёт, пока новая библиотека не готова. */
	private static int build(CommandSourceStack source) {
		if (building) {
			source.sendFailure(Component.translatable("commands.dragonfly.engine.busy"));
			return 0;
		}
		building = true;
		source.sendSuccess(() -> Component.translatable("commands.dragonfly.engine.building"), true);
		Thread.ofPlatform().daemon().name("dragonfly-build").start(() -> {
			long start = System.nanoTime();
			Deque<String> last = new ArrayDeque<>();
			Component said;
			boolean done = false;
			try {
				String result = Engines.rebuild(line -> {
					last.addLast(line);
					if (last.size() > LAST) {
						last.removeFirst();
					}
				});
				said = Component.literal("%s (%.1f с)".formatted(result, (System.nanoTime() - start) / 1e9));
				done = true;
			} catch (Exception failed) {
				said = Component.literal(String.join("\n", last) + "\n" + failed.getMessage());
			} finally {
				building = false;
			}
			Component text = said;
			boolean success = done;
			source.getServer().execute(() -> {
				if (success) {
					source.sendSuccess(() -> text, true);
				} else {
					source.sendFailure(text);
				}
			});
		});
		return 1;
	}
}
