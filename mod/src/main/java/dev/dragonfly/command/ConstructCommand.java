package dev.dragonfly.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.Comparator;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** {@code /construct}: собрать, толкнуть, показать список. */
public final class ConstructCommand {
	private ConstructCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("construct").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("assemble").then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.argument("to", BlockPosArgument.blockPos())
						.executes(c -> assemble(c.getSource(), BlockPosArgument.getLoadedBlockPos(c, "from"), BlockPosArgument.getLoadedBlockPos(c, "to"))))))
				.then(Commands.literal("push").then(Commands.argument("velocity", Vec3Argument.vec3(false))
						.executes(c -> push(c.getSource(), Vec3Argument.getVec3(c, "velocity").subtract(c.getSource().getPosition()), 0))
						.then(Commands.argument("spin", FloatArgumentType.floatArg()).executes(c -> push(c.getSource(),
								Vec3Argument.getVec3(c, "velocity").subtract(c.getSource().getPosition()), FloatArgumentType.getFloat(c, "spin"))))))
				.then(Commands.literal("list").executes(c -> list(c.getSource()))));
	}

	private static int assemble(CommandSourceStack source, BlockPos from, BlockPos to) {
		try {
			ServerConstruct construct = Assembly.assemble(source.getLevel(), Assembly.box(source.getLevel(), from, to));
			source.sendSuccess(() -> Component.literal("Конструкция " + construct.uuid), true);
			return 1;
		} catch (IllegalArgumentException refused) {
			source.sendFailure(Component.literal("Не собрать: " + refused.getMessage()));
			return 0;
		}
	}

	/** Ближайшая к тому, кто спрашивает. */
	private static Optional<ServerConstruct> nearest(CommandSourceStack source) {
		Vec3 here = source.getPosition();
		return ServerConstructs.of(source.getLevel()).all().stream().min(Comparator.comparingDouble(c -> c.bounds().distanceToSqr(here)));
	}

	/** Даёт ближайшей скорость: относительные координаты {@code ~ ~1 ~} — это блоки в секунду. */
	private static int push(CommandSourceStack source, Vec3 velocity, float spin) {
		return nearest(source).map(construct -> {
			ServerConstructs.of(source.getLevel()).launch(construct, velocity, new Vec3(0, spin, 0));
			return 1;
		}).orElseGet(() -> {
			source.sendFailure(Component.literal("Конструкций рядом нет"));
			return 0;
		});
	}

	private static int list(CommandSourceStack source) {
		var all = ServerConstructs.of(source.getLevel()).all();
		for (ServerConstruct construct : all) {
			Vec3 at = construct.bounds().getCenter();
			source.sendSuccess(() -> Component.literal("%s: %.1f %.1f %.1f, скорость %.2f%s".formatted(construct.uuid, at.x, at.y, at.z,
					construct.velocity().length(), construct.asleep() ? ", спит" : "")), false);
		}
		return all.size();
	}
}
