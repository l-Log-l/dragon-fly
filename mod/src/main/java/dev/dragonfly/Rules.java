package dev.dragonfly;

import net.fabricmc.fabric.api.gamerule.v1.CustomGameRuleCategory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.gamerules.GameRule;
import dev.dragonfly.construct.ServerConstructs;

/** Правила игры, которые добавляет мод: {@code /gamerule dragonfly:…}. */
public final class Rules {
	private static final CustomGameRuleCategory OURS = new CustomGameRuleCategory(DragonFly.id("constructs"),
			Component.translatable("gamerule.category.dragonfly.constructs").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD));

	/** Ломают ли блоки удары конструкций. */
	public static final GameRule<Boolean> BREAK_BLOCKS = GameRuleBuilder.forBoolean(true).category(OURS).buildAndRegister(DragonFly.id("impacts_break_blocks"));
	/** Ранят ли удары конструкций. */
	public static final GameRule<Boolean> HURT = GameRuleBuilder.forBoolean(true).category(OURS).buildAndRegister(DragonFly.id("impacts_hurt"));

	private Rules() {
	}

	/** Вызов регистрирует правила, пока реестры ещё открыты. */
	static void register() {
		GameRuleEvents.changeCallback(BREAK_BLOCKS).register((breaks, server) -> server.getAllLevels().forEach(level -> ServerConstructs.of(level).breaks(breaks)));
	}
}
