package dev.dragonfly.cookbook;

import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.ConstructEvents;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

/** Рецепт: у корабля есть хозяин, и чужим его не взять. */
public final class Owners {
	//region owner-data
	/** Кто собрал; {@code null} — никто: сам отвалился или построен командой. Кусок, который отвалится, останется его же. */
	public static final ConstructData<UUID> OWNER = ConstructData.<UUID>create(Cookbook.id("owner"), UUIDUtil.CODEC, null).inherited();
	//endregion

	private Owners() {
	}

	//region owners
	public static boolean may(Player player, Construct ship) {
		UUID owner = ship.get(OWNER);
		return owner == null || owner.equals(player.getUUID()) || !CookbookSettings.OWNERS.get();
	}

	public static void register() {
		ConstructEvents.ASSEMBLE.register(request -> {
			if (request.player() == null) {
				return;
			}
			if (request.from() == null) {
				// с этим корабль и появится
				request.set(OWNER, request.player().getUUID());
			} else if (!may(request.player(), request.from())) {
				request.refuse(Component.translatable("cookbook.dragonfly_cookbook.foreign"));
			}
		});
		// взять грави-пушкой, толкнуть, закрепить, посадить
		ConstructEvents.GRAB.register(Owners::may);
		// блоки корабля — настоящие блоки, поэтому о них говорят и обычные события
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
			Construct ship = Construct.at(level, pos);
			return ship == null || may(player, ship);
		});
	}
	//endregion
}
