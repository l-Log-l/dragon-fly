package dev.dragonfly.construct;

import dev.dragonfly.net.BeaconPayload;
import dev.dragonfly.yard.Yard;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.component.LodestoneTracker;

/** Компас ведёт к кораблю и тогда, когда корабля не видно или он вовсе не загружен: где тот сейчас, игроку говорит сервер. */
final class Beacons {
	private Beacons() {
	}

	static void tell(ServerLevel level, ServerConstructs constructs) {
		for (ServerPlayer player : level.players()) {
			Set<BlockPos> asked = new HashSet<>();
			Consumer<GlobalPos> ask = at -> {
				if (at.dimension() == level.dimension() && Yard.contains(at.pos())) {
					asked.add(at.pos());
				}
			};
			Inventory things = player.getInventory();
			for (int i = 0; i < things.getContainerSize(); i++) {
				LodestoneTracker tracker = things.getItem(i).get(DataComponents.LODESTONE_TRACKER);
				if (tracker != null) {
					tracker.target().ifPresent(ask);
				}
			}
			player.getLastDeathLocation().ifPresent(ask);
			for (BlockPos at : asked) {
				ServerConstruct ship = constructs.at(at.getX(), at.getZ());
				if ((ship == null || !ship.watchers.containsKey(player)) && ServerPlayNetworking.canSend(player, BeaconPayload.TYPE)) {
					ServerPlayNetworking.send(player, new BeaconPayload(at, Optional.ofNullable(constructs.where(at))));
				}
			}
		}
	}
}
