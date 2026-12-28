package dev.dragonfly.content;

import dev.dragonfly.construct.Rigging;
import dev.dragonfly.construct.ServerConstructs;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/** Моток верёвки: щёлкнули по одному блоку, потом по другому — и они связаны. Как она себя ведёт дальше, знает {@link Rigging}. */
public final class RopeItem extends Item {
	public RopeItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		if (context.getPlayer() == null || !context.getPlayer().mayBuild()) {
			return InteractionResult.PASS;
		}
		if (context.getPlayer() instanceof ServerPlayer player) {
			BlockHitResult hit = new BlockHitResult(context.getClickLocation(), context.getClickedFace(), context.getClickedPos(), context.isInside());
			ServerConstructs.of(player.level()).rigging().press(player, hit, context.getItemInHand());
		}
		return InteractionResult.SUCCESS;
	}

	/** В воздух — смотать обратно. Что у него в руке, знает сервер, поэтому и рукой махнёт он. */
	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		return player instanceof ServerPlayer one && ServerConstructs.of(one.level()).rigging().wind(one) ? InteractionResult.SUCCESS_SERVER : InteractionResult.PASS;
	}

	@Override
	public void appendHoverText(ItemStack coil, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
		lines.accept(Component.translatable("item.dragonfly.rope.use", (int) Rigging.COIL).withStyle(ChatFormatting.GRAY));
		lines.accept(Component.translatable("item.dragonfly.rope.hands").withStyle(ChatFormatting.GRAY));
		lines.accept(Component.translatable("item.dragonfly.rope.cut").withStyle(ChatFormatting.GRAY));
	}
}
