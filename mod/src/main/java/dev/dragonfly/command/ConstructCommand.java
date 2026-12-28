package dev.dragonfly.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/** {@code /construct}: собрать, спустить, посадить, толкнуть, показать список. */
public final class ConstructCommand {
	private ConstructCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("construct").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("assemble").then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.argument("to", BlockPosArgument.blockPos())
						.executes(c -> assemble(c.getSource(), BlockPosArgument.getLoadedBlockPos(c, "from"), BlockPosArgument.getLoadedBlockPos(c, "to"))))))
				.then(Commands.literal("launch").then(Commands.argument("block", BlockPosArgument.blockPos())
						.executes(c -> launch(c.getSource(), BlockPosArgument.getLoadedBlockPos(c, "block")))))
				.then(Commands.literal("land").executes(c -> land(c.getSource())))
				.then(Commands.literal("push").then(Commands.argument("velocity", Vec3Argument.vec3(false))
						.executes(c -> push(c.getSource(), Vec3Argument.getVec3(c, "velocity").subtract(c.getSource().getPosition()), 0))
						.then(Commands.argument("spin", FloatArgumentType.floatArg()).executes(c -> push(c.getSource(),
								Vec3Argument.getVec3(c, "velocity").subtract(c.getSource().getPosition()), FloatArgumentType.getFloat(c, "spin"))))))
				.then(Commands.literal("list").executes(c -> list(c.getSource()))));
	}

	private interface Work {
		Component run() throws AssemblyException;
	}

	/** Делает и рассказывает, что вышло. */
	private static int report(CommandSourceStack source, Work work) {
		try {
			Component done = work.run();
			source.sendSuccess(() -> done, true);
			return 1;
		} catch (AssemblyException refused) {
			source.sendFailure(refused.reason());
			return 0;
		}
	}

	private static Component assembled(ServerConstruct construct) {
		return Component.translatable("commands.dragonfly.construct.assembled", construct.uuid.toString());
	}

	private static int assemble(CommandSourceStack source, BlockPos from, BlockPos to) {
		return report(source, () -> assembled(Assembly.assemble(source.getLevel(), Assembly.box(source.getLevel(), from, to), source.getPlayer())));
	}

	/** Спускает всё, что связано с этим блоком. */
	private static int launch(CommandSourceStack source, BlockPos block) {
		return report(source, () -> assembled(Assembly.launch(source.getLevel(), block, source.getPlayer())));
	}

	/** Сажает ближайшую. */
	private static int land(CommandSourceStack source) {
		return report(source, () -> {
			ServerConstruct construct = nearest(source).orElseThrow(() -> new AssemblyException(Component.translatable("commands.dragonfly.construct.none")));
			ServerConstructs.of(source.getLevel()).land(construct, source.getPlayer());
			return Component.translatable("commands.dragonfly.construct.landing", construct.uuid.toString());
		});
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
			source.sendFailure(Component.translatable("commands.dragonfly.construct.none"));
			return 0;
		});
	}

	private static String number(double value) {
		return String.format(Locale.ROOT, "%.1f", value);
	}

	private static int list(CommandSourceStack source) {
		var all = ServerConstructs.of(source.getLevel()).all();
		for (ServerConstruct construct : all) {
			Vec3 at = construct.bounds().getCenter();
			source.sendSuccess(() -> Component.translatable(construct.asleep() ? "commands.dragonfly.construct.asleep" : "commands.dragonfly.construct.awake",
					construct.uuid.toString(), number(at.x), number(at.y), number(at.z), number(construct.velocity().length())), false);
		}
		return all.size();
	}
}
