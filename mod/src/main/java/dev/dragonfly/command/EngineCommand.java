package dev.dragonfly.command;

import com.mojang.brigadier.CommandDispatcher;
import dev.dragonfly.construct.Physics;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineException;
import dev.dragonfly.engine.Engines;
import dev.dragonfly.engine.protocol.Head;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/** {@code /dragonengine info | reload | reloadbuild}: что делает движок и как сменить его, не выходя из игры. */
public final class EngineCommand {
	/** Сколько последних строк сборки показать, если она не удалась. */
	private static final int LAST = 8;

	private static volatile boolean building;

	private EngineCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("dragonengine").requires(Commands.hasPermission(Commands.LEVEL_ADMINS))
				.then(Commands.literal("info").executes(c -> info(c.getSource())))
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
						String.format(Locale.ROOT, "%.2f", head.micros / 1000.0), head.awake + head.asleep, head.asleep, head.waiting, head.groups, head.contacts,
						head.unsolved), false);
			}
		}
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
