package dev.dragonfly.content;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * Киянка корабела. Удар по постройке спускает её, по конструкции — сажает. Крадучись ею отмечают два угла коробки: тогда удар берёт
 * ровно то, что в ней, а на самой конструкции — отделяет эту часть.
 */
public final class MalletItem extends Item {
	/** Столько тиков между ударами: второй щелчок по ещё не осевшей постройке почти всегда случаен. */
	private static final int REST = 10;

	public MalletItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer player)) {
			return InteractionResult.SUCCESS;
		}
		BlockPos pos = context.getClickedPos();
		ItemStack mallet = context.getItemInHand();
		Corners corners = Corners.of(mallet, level);
		if (player.isSecondaryUseActive()) {
			mallet.set(Contents.CORNERS, Corners.mark(corners, level, pos));
			level.playSound(null, pos, SoundEvents.WOOD_HIT, SoundSource.PLAYERS, 0.5f, 1.4f);
			return InteractionResult.SUCCESS_SERVER;
		}
		try {
			strike(level, pos, player, corners);
			mallet.remove(Contents.CORNERS);
			player.getCooldowns().addCooldown(mallet, REST);
			level.playSound(null, pos, SoundEvents.WOOD_PLACE, SoundSource.PLAYERS, 1, 0.7f);
		} catch (AssemblyException refused) {
			Shipyards.say(player, refused.reason());
			level.playSound(null, pos, SoundEvents.WOOD_HIT, SoundSource.PLAYERS, 0.6f, 0.6f);
		}
		return InteractionResult.SUCCESS_SERVER;
	}

	private static void strike(ServerLevel level, BlockPos pos, ServerPlayer player, Corners corners) throws AssemblyException {
		if (corners != null) {
			if (corners.second().isEmpty()) {
				throw new AssemblyException(Component.translatable("item.dragonfly.mallet.second"));
			}
			Shipyards.box(level, corners.first(), corners.second().get(), player);
			return;
		}
		ServerConstruct construct = ServerConstructs.at(level, pos);
		if (construct == null) {
			Shipyards.launch(level, pos, player);
		} else {
			Shipyards.land(construct, player);
		}
	}

	@Override
	public void appendHoverText(ItemStack mallet, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
		lines.accept(Component.translatable("item.dragonfly.mallet.strike").withStyle(ChatFormatting.GRAY));
		lines.accept(Component.translatable("item.dragonfly.mallet.sneak").withStyle(ChatFormatting.GRAY));
	}

	/** Крадучись в воздух — забыть отмеченное. */
	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack mallet = player.getItemInHand(hand);
		if (!player.isSecondaryUseActive() || !mallet.has(Contents.CORNERS)) {
			return InteractionResult.PASS;
		}
		mallet.remove(Contents.CORNERS);
		return InteractionResult.SUCCESS;
	}
}
