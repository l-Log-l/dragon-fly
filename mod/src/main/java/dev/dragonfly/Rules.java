package dev.dragonfly;

import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.net.LimitPayload;
import net.fabricmc.fabric.api.gamerule.v1.CustomGameRuleCategory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRule;

/** Правила игры, которые добавляет мод: {@code /gamerule dragonfly:…}. */
public final class Rules {
	private static final CustomGameRuleCategory OURS = new CustomGameRuleCategory(DragonFly.id("constructs"),
			Component.translatable("gamerule.category.dragonfly.constructs").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));

	/** Ломают ли блоки удары конструкций. */
	public static final GameRule<Boolean> BREAK_BLOCKS = GameRuleBuilder.forBoolean(true).category(OURS).buildAndRegister(DragonFly.id("impacts_break_blocks"));
	/** Ранят ли удары конструкций. */
	public static final GameRule<Boolean> HURT = GameRuleBuilder.forBoolean(true).category(OURS).buildAndRegister(DragonFly.id("impacts_hurt"));

	/** Заводятся ли на конструкциях мобы сами, как на земле. */
	public static final GameRule<Boolean> MOBS_ABOARD = GameRuleBuilder.forBoolean(true).category(OURS).buildAndRegister(DragonFly.id("mobs_spawn_aboard"));

	/** Сколько блоков самое большее спустит киянка. */
	public static final GameRule<Integer> MOST_BLOCKS = GameRuleBuilder.forInteger(32_768).range(1, 1 << 20).category(OURS).buildAndRegister(DragonFly.id("construct_blocks"));

	private Rules() {
	}

	/** Вызов регистрирует правила, пока реестры ещё открыты. */
	static void register() {
		GameRuleEvents.changeCallback(BREAK_BLOCKS).register((breaks, server) -> server.getAllLevels().forEach(level -> ServerConstructs.of(level).breaks(breaks)));
		GameRuleEvents.changeCallback(MOST_BLOCKS).register((most, server) -> server.getPlayerList().getPlayers().forEach(player -> tell(player, most)));
		ServerPlayConnectionEvents.JOIN.register((connection, sender, server) -> tell(connection.player, connection.player.level().getGameRules().get(MOST_BLOCKS)));
	}

	private static void tell(ServerPlayer player, int most) {
		if (ServerPlayNetworking.canSend(player, LimitPayload.TYPE)) {
			ServerPlayNetworking.send(player, new LimitPayload(most));
		}
	}
}
