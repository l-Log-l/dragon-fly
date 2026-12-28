package dev.dragonfly.cookbook.client;

import net.fabricmc.api.ClientModInitializer;

/** Рецепты, которым нужен экран. */
public final class CookbookClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		NamePlates.register();
	}
}
