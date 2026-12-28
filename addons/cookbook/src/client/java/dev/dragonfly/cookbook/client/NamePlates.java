package dev.dragonfly.cookbook.client;

import dev.dragonfly.api.Construct;
import dev.dragonfly.api.client.ClientConstructEvents;
import dev.dragonfly.cookbook.CookbookSettings;
import dev.dragonfly.cookbook.ShipNames;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Рецепт: рисуем вместе с кораблём. Над названным висит его имя. */
public final class NamePlates {
	private NamePlates() {
	}

	//region plates
	public static void register() {
		ClientConstructEvents.DRAW.register(scene -> {
			// от имени в тенях толку нет, а по F1 игра прячет все имена
			if (scene.shadow() || !Minecraft.renderNames() || !CookbookSettings.NAMES.get()) {
				return;
			}
			for (Construct ship : Construct.all(scene.level())) {
				String name = ship.get(ShipNames.NAME);
				AABB box = ship.bounds();
				if (name.isEmpty() || !scene.sees(box.inflate(0, 1, 0))) {
					continue;
				}
				// toWorld говорит, где корабль виден в этом кадре, поэтому надпись едет без рывков. Висит она в мире и не кренится
				Vec3 over = ship.toWorld(ship.yard().getCenter()).add(0, box.getYsize() / 2, 0);
				scene.at(over, here -> here.nodes().submitNameTag(here.poses(), Vec3.ZERO, 0, Component.literal(name), true, LightTexture.FULL_BRIGHT,
						here.camera().pos.distanceToSqr(over), here.camera()));
			}
		});
	}
	//endregion
}
