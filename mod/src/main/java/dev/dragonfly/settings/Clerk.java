package dev.dragonfly.settings;

import com.mojang.logging.LogUtils;
import dev.dragonfly.api.settings.Setting;
import dev.dragonfly.net.SettingPayload;
import dev.dragonfly.net.SettingsPayload;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;

/** Настройки со стороны сервера: рассказывает их игрокам и слушает тех, кому можно их менять. */
public final class Clerk {
	private static final Logger LOGGER = LogUtils.getLogger();

	private Clerk() {
	}

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTING.register(server -> Book.shared().forEach(entry -> load(entry, server.getWorldData().getGameRules())));
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			if (server.isDedicatedServer()) {
				Book.note();
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> Book.shared().forEach(Entry::leave));
		ServerPlayConnectionEvents.JOIN.register((connection, sender, server) -> {
			Map<Identifier, String> all = new HashMap<>();
			Book.shared().forEach(entry -> all.put(entry.id(), written(entry)));
			send(connection.player, new SettingsPayload(all));
		});
		ServerPlayNetworking.registerGlobalReceiver(SettingPayload.TYPE, (payload, context) -> change(context.player(), payload));
	}

	private static <T> void load(Entry<T> entry, GameRules rules) {
		if (entry.rule != null) {
			entry.arrive(rules.get(entry.rule));
		}
	}

	private static <T> String written(Entry<T> entry) {
		return entry.kind.write(entry.get());
	}

	private static void send(ServerPlayer player, SettingsPayload payload) {
		if (ServerPlayNetworking.canSend(player, SettingsPayload.TYPE)) {
			ServerPlayNetworking.send(player, payload);
		}
	}

	/** Всем: теперь она такая. */
	static void tell(MinecraftServer server, Entry<?> entry) {
		SettingsPayload payload = new SettingsPayload(Map.of(entry.id(), written(entry)));
		server.getPlayerList().getPlayers().forEach(player -> send(player, payload));
	}

	/** Может ли он это: оператор или хозяин своего мира. Хозяину читы для этого не нужны: и мир, и машина — его. */
	public static boolean may(ServerPlayer player, Permission needs) {
		return player.level().getServer().isSingleplayerOwner(player.nameAndId()) || player.permissions().hasPermission(needs);
	}

	private static void change(ServerPlayer player, SettingPayload payload) {
		Entry<?> entry = Book.find(payload.id());
		if (entry == null || entry.keeper.needs == null) {
			return;
		}
		if (may(player, entry.keeper.needs) && set(player.level().getServer(), entry, payload.value())) {
			admins(player, said(entry));
		} else {
			LOGGER.warn("{} не может поставить {}={}", player.getPlainTextName(), payload.id(), payload.value());
		}
		// на экране у него уже то, что он выбрал, и ждёт он ответа, даже если ничего не сменилось
		send(player, new SettingsPayload(Map.of(entry.id(), written(entry))));
	}

	/** Меняет настройку мира или сервера и рассказывает о ней всем, кто вошёл. */
	public static <T> void set(MinecraftServer server, Setting<T> setting, T value) {
		Entry<T> entry = (Entry<T>) setting;
		T now = entry.kind.fit(value);
		if (entry.rule != null) {
			server.getWorldData().getGameRules().set(entry.rule, now, server);
		} else {
			entry.choose(now);
			tell(server, entry);
		}
	}

	/** То же, но словами; {@code false} — это не значение. */
	public static <T> boolean set(MinecraftServer server, Entry<T> entry, String text) {
		T read = entry.kind.read(text);
		if (read == null) {
			return false;
		}
		set(server, entry, read);
		return true;
	}

	/** «Настройка … теперь …». */
	public static <T> Component said(Setting<T> setting) {
		Entry<T> entry = (Entry<T>) setting;
		return Component.translatable("commands.dragonfly.setting.set", entry.title(), entry.said(entry.get()));
	}

	/** Пишет остальным операторам и в журнал, как о любой команде. Самому игроку — нет: он и так видит это на экране. */
	public static void admins(ServerPlayer player, Component what) {
		MinecraftServer server = player.level().getServer();
		Component text = Component.translatable("chat.type.admin", player.getDisplayName(), what).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
		GameRules rules = player.level().getGameRules();
		if (rules.get(GameRules.SEND_COMMAND_FEEDBACK)) {
			server.getPlayerList().getPlayers().stream().filter(other -> other != player && server.getPlayerList().isOp(other.nameAndId())).forEach(other -> other.sendSystemMessage(text));
		}
		if (rules.get(GameRules.LOG_ADMIN_COMMANDS)) {
			server.sendSystemMessage(text);
		}
	}
}
