package dev.dragonfly.content;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.Selection;
import dev.dragonfly.construct.ServerConstructs;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Клей корабела: им обводят области, которые {@link CradleBlock стапель} соберёт в одно целое. Два щелчка — два угла, удар снимает клей,
 * а щелчок крадучись обхватывает сразу всю постройку.
 */
public final class GlueItem extends CornersItem {
	/** Дальше этого клей не снять, блоков. Это не длина рук: область видно издалека, и рядом с ней стоять незачем. */
	public static final double FAR = 64;

	public GlueItem(Properties properties) {
		super(properties);
	}

	/** Раньше самого блока: клеем обводят и сундук, и дверь, и сам стапель, а не открывают их. */
	public static InteractionResult press(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		ItemStack glue = player.getItemInHand(hand);
		if (!(glue.getItem() instanceof GlueItem) || player.isSpectator() || !player.mayBuild()) {
			return InteractionResult.PASS;
		}
		if (player instanceof ServerPlayer gluer) {
			try {
				Assembly.allow(gluer);
				mark(gluer, gluer.level(), glue, hit.getBlockPos());
			} catch (AssemblyException refused) {
				refuse(gluer, gluer.level(), hit.getBlockPos(), refused.reason());
			}
		}
		return InteractionResult.SUCCESS;
	}

	private static void mark(ServerPlayer player, ServerLevel level, ItemStack glue, BlockPos pos) throws AssemblyException {
		Corners known = Corners.of(glue, level);
		glue.remove(Contents.CORNERS);
		if (player.isSecondaryUseActive()) {
			if (known != null) {
				say(player, "item.dragonfly.glue.forgotten");
				return;
			}
			stick(player, level, pos, around(level, pos));
			return;
		}
		Corners now = Corners.mark(known, level, pos);
		if (now.second().isPresent()) {
			stick(player, level, pos, Patch.of(now.first(), pos));
			return;
		}
		glue.set(Contents.CORNERS, now);
		sound(level, pos, SoundEvents.HONEY_BLOCK_HIT, 1.4f);
	}

	/** Коробка вокруг всего, что связано с этим блоком. */
	private static Patch around(ServerLevel level, BlockPos pos) throws AssemblyException {
		int most = Tuning.MOST_BLOCKS.get();
		Selection selection = new Selection(level, pos, most);
		selection.grow(Integer.MAX_VALUE);
		if (selection.tooMany() || selection.blocks().isEmpty()) {
			throw new AssemblyException(Component.translatable(selection.tooMany() ? "item.dragonfly.glue.endless" : "construct.dragonfly.refusal.nothing", most));
		}
		return Patch.around(selection.blocks());
	}

	private static void stick(ServerPlayer player, ServerLevel level, BlockPos pos, Patch patch) {
		if (patch.longest() > Patch.LONGEST) {
			refuse(player, level, pos, Component.translatable("item.dragonfly.glue.too_long", Patch.LONGEST));
		} else if (!level.mayInteract(player, patch.low()) || !level.mayInteract(player, patch.high())) {
			refuse(player, level, pos, Component.translatable("item.dragonfly.glue.forbidden"));
		} else if (!ServerConstructs.of(level).glue(patch)) {
			boolean known = ServerConstructs.of(level).glue().all().contains(patch);
			refuse(player, level, pos, Component.translatable(known ? "item.dragonfly.glue.already" : "item.dragonfly.glue.too_much"));
		} else {
			sound(level, pos, SoundEvents.HONEY_BLOCK_PLACE, 1);
			say(player, "item.dragonfly.glue.stuck", patch.size().getX(), patch.size().getY(), patch.size().getZ());
		}
	}

	/** Игрок сорвал клей с этой области. */
	public static void tear(ServerPlayer player, Patch patch) {
		ServerLevel level = player.level();
		if (player.isSpectator() || !player.mayBuild() || !(player.getMainHandItem().getItem() instanceof GlueItem) || Gluers.distance(level, player.getEyePosition(), patch) > FAR
				|| !level.mayInteract(player, patch.low()) || !level.mayInteract(player, patch.high())) {
			return;
		}
		try {
			Assembly.allow(player);
		} catch (AssemblyException refused) {
			say(player, refused.reason());
			return;
		}
		if (ServerConstructs.of(level).unglue(patch)) {
			sound(level, player.blockPosition(), SoundEvents.HONEY_BLOCK_BREAK, 1.2f);
			say(player, "item.dragonfly.glue.torn");
		}
	}

	private static void refuse(ServerPlayer player, ServerLevel level, BlockPos pos, Component why) {
		say(player, why);
		sound(level, pos, SoundEvents.HONEY_BLOCK_SLIDE, 0.6f);
	}

	private static void say(ServerPlayer player, String what, Object... parts) {
		say(player, Component.translatable(what, parts));
	}

	private static void say(ServerPlayer player, Component what) {
		Shipyards.say(player, what);
	}

	private static void sound(ServerLevel level, BlockPos pos, SoundEvent sound, float pitch) {
		level.playSound(null, pos, sound, SoundSource.PLAYERS, 0.8f, pitch);
	}

	@Override
	public void appendHoverText(ItemStack glue, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
		for (String line : new String[] {"use", "sneak", "hit"}) {
			lines.accept(Component.translatable("item.dragonfly.glue." + line).withStyle(ChatFormatting.GRAY));
		}
	}
}
