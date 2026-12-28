package dev.dragonfly.cookbook;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.dragonfly.api.AssemblyException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Команды, которыми рецепты пробуют в игре: {@code /cookbook home [set]}, {@code claim ОТ ДО}, {@code meteor}, {@code snake}. */
final class CookbookCommands {
	private static final SimpleCommandExceptionType NO_HOME = new SimpleCommandExceptionType(Component.translatable("cookbook.dragonfly_cookbook.home.none"));

	/** Работа, которая может не выйти: причину увидит тот, кто позвал. */
	private interface Work {
		void run(ServerPlayer player) throws AssemblyException;
	}

	private CookbookCommands() {
	}

	static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, access, side) -> dispatcher.register(Commands.literal("cookbook")
				.then(Commands.literal("home").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					if (!Homes.of(player.level()).go(player)) {
						throw NO_HOME.create();
					}
					return 1;
				}).then(Commands.literal("set").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					Homes.of(player.level()).set(player);
					c.getSource().sendSuccess(() -> Component.translatable("cookbook.dragonfly_cookbook.home.set"), false);
					return 1;
				})))
				.then(Commands.literal("claim").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.argument("to", BlockPosArgument.blockPos()).executes(c -> {
							BoundingBox box = BoundingBox.fromCorners(BlockPosArgument.getBlockPos(c, "from"), BlockPosArgument.getBlockPos(c, "to"));
							Claims.of(c.getSource().getLevel()).add(c.getSource().getLevel(), box);
							c.getSource().sendSuccess(() -> Component.translatable("cookbook.dragonfly_cookbook.claim"), true);
							return 1;
						}))))
				.then(Commands.literal("meteor").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(run(player -> Meteor.fall(player.level(), player.pick(128, 1, false).getLocation()))))
				.then(Commands.literal("snake").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(run(player -> Snake.lay(player.level(), player.pick(32, 1, false).getLocation().add(0, 0.6, 0), 12))))));
	}

	private static Command<CommandSourceStack> run(Work work) {
		return c -> {
			try {
				work.run(c.getSource().getPlayerOrException());
				return 1;
			} catch (AssemblyException refused) {
				c.getSource().sendFailure(refused.reason());
				return 0;
			}
		};
	}
}
