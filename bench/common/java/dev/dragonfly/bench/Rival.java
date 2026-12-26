package dev.dragonfly.bench;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Один из двух модов. Оба собирают одинаково: своей командой, как это сделал бы игрок. */
public interface Rival {
	/** @param handle чем конструкцию называет сам мод */
	record Body(Object handle, Vec3 center, Vec3 velocity, double bottom, double top) {
	}

	/** Команда, которая собирает всё от одного блока до другого. */
	String assembly();

	List<Body> bodies(ServerLevel level);

	void launch(ServerLevel level, Object handle, Vec3 velocity, Vec3 spin);

	/** Убирает все конструкции вместе с блоками. */
	void clear(ServerLevel level);

	/** Сколько микросекунд занял последний шаг физики, если мод считает её в стороне от потока сервера. */
	default long aside(ServerLevel level) {
		return 0;
	}

	/** Сколько групп мод в этот тик посчитал замедленно, чтобы уложиться в срок. */
	default int slowed(ServerLevel level) {
		return 0;
	}

	default void assemble(ServerLevel level, BlockPos from, BlockPos to) {
		run(level.getServer(), "%s %d %d %d %d %d %d".formatted(assembly(), from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ()));
	}

	static void run(MinecraftServer server, String command) {
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
	}
}
