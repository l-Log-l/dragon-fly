package dev.dragonfly.content;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Предмет, которым отмечают {@link Corners углы коробки}. */
public abstract class CornersItem extends Item {
	protected CornersItem(Properties properties) {
		super(properties);
	}

	/** Крадучись в воздух — забыть отмеченное. */
	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack tool = player.getItemInHand(hand);
		if (!player.isSecondaryUseActive() || !tool.has(Contents.CORNERS)) {
			return InteractionResult.PASS;
		}
		tool.remove(Contents.CORNERS);
		return InteractionResult.SUCCESS;
	}
}
