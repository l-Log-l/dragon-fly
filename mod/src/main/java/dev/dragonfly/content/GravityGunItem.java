package dev.dragonfly.content;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/**
 * Грави-пушка: берёт конструкцию издалека, носит, крутит, бросает и закрепляет в воздухе. Кнопками её управляет клиент, а на сервере
 * всё решают {@link dev.dragonfly.construct.Grips хватки}.
 */
public final class GravityGunItem extends Item {
	/** Клавиша поворота: её подпись нужна и подсказке. */
	public static final String TURN = "key.dragonfly.turn";

	public GravityGunItem(Properties properties) {
		super(properties);
	}

	@Override
	public void appendHoverText(ItemStack gun, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
		line(lines, "take", "key.use");
		line(lines, "throw", "key.attack");
		lines.accept(Component.translatable("item.dragonfly.gravity_gun.wheel").withStyle(ChatFormatting.GRAY));
		line(lines, "turn", TURN);
		line(lines, "pin", "key.pickItem");
	}

	private static void line(Consumer<Component> lines, String what, String key) {
		lines.accept(Component.translatable("item.dragonfly.gravity_gun." + what, Component.keybind(key).withStyle(ChatFormatting.LIGHT_PURPLE)).withStyle(ChatFormatting.GRAY));
	}
}
