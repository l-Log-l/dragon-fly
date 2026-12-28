package dev.dragonfly.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.dragonfly.DragonFly;
import dev.dragonfly.net.OpenPayload;
import dev.dragonfly.settings.Book;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.settings.Entry;
import dev.dragonfly.settings.Kind;
import java.util.Arrays;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** {@code /dragonfly} открывает настройки, {@code /dragonfly setting} показывает и меняет общие для сервера: у консоли экрана нет. */
public final class SettingCommand {
	private static final SimpleCommandExceptionType BLIND = new SimpleCommandExceptionType(Component.translatable("commands.dragonfly.setting.blind"));
	private static final DynamicCommandExceptionType UNKNOWN = new DynamicCommandExceptionType(name -> Component.translatable("commands.dragonfly.setting.unknown", name));
	private static final SimpleCommandExceptionType RIGHTS = new SimpleCommandExceptionType(Component.translatable("screen.dragonfly.locked.rights"));
	private static final Dynamic2CommandExceptionType WRONG = new Dynamic2CommandExceptionType((value, range) -> Component.translatable("commands.dragonfly.setting.wrong", value, range));

	private SettingCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("dragonfly").executes(c -> open(c.getSource()))
				.then(Commands.literal("setting").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> all(c.getSource()))
						.then(Commands.argument("setting", IdentifierArgument.id())
								.suggests((c, builder) -> SharedSuggestionProvider.suggestResource(Book.shared().map(Entry::id), builder)).executes(c -> tell(c.getSource(), find(c)))
								.then(Commands.argument("value", StringArgumentType.word())
										.suggests((c, builder) -> SharedSuggestionProvider.suggest(ideas(find(c)), builder)).executes(c -> set(c.getSource(), find(c), StringArgumentType.getString(c, "value")))))));
	}

	private static int open(CommandSourceStack source) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayer();
		if (player == null) {
			return all(source);
		}
		if (!ServerPlayNetworking.canSend(player, OpenPayload.TYPE)) {
			throw BLIND.create();
		}
		ServerPlayNetworking.send(player, new OpenPayload(DragonFly.id("effects")));
		return 1;
	}

	/** Своё имя можно писать и без {@code dragonfly:}. */
	private static Entry<?> find(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
		Identifier id = IdentifierArgument.getId(context, "setting");
		Entry<?> entry = Book.find(id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? DragonFly.id(id.getPath()) : id);
		if (entry == null || entry.keeper.needs == null) {
			throw UNKNOWN.create(id.toString());
		}
		return entry;
	}

	/** Что предложить: у выбора и да-нет — всё, у числа — края, обычное и то, что сейчас. */
	private static <T> List<String> ideas(Entry<T> entry) {
		return switch (entry.kind) {
			case Kind.Toggle ignored -> List.of("true", "false");
			case Kind.Choice<?> choice -> Arrays.asList(choice.range().split(", "));
			case Kind.Number number -> List.of(String.valueOf(number.least()), entry.kind.write(entry.usual()), entry.kind.write(entry.get()), String.valueOf(number.most()));
			case Kind.Part ignored -> List.of("0", "0.5", "1", entry.kind.write(entry.get()));
		};
	}

	private static int all(CommandSourceStack source) {
		List<Entry<?>> shared = Book.shared().toList();
		shared.forEach(entry -> source.sendSuccess(() -> line(entry), false));
		return shared.size();
	}

	private static int tell(CommandSourceStack source, Entry<?> entry) {
		source.sendSuccess(() -> line(entry), false);
		if (entry.about() != null) {
			source.sendSuccess(entry::about, false);
		}
		return 1;
	}

	private static <T> Component line(Entry<T> entry) {
		return Component.translatable("commands.dragonfly.setting.line", entry.id().toString(), entry.kind.write(entry.get()), entry.title(), entry.said(entry.get()), entry.kind.range());
	}

	private static int set(CommandSourceStack source, Entry<?> entry, String text) throws CommandSyntaxException {
		if (!source.permissions().hasPermission(entry.keeper.needs)) {
			throw RIGHTS.create();
		}
		if (!Clerk.set(source.getServer(), entry, text)) {
			throw WRONG.create(text, entry.kind.range());
		}
		source.sendSuccess(() -> Clerk.said(entry), true);
		return 1;
	}
}
