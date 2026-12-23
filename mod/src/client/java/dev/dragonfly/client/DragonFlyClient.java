package dev.dragonfly.client;

import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.RidePayload;
import dev.dragonfly.net.VanishPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class DragonFlyClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientPlayNetworking.registerGlobalReceiver(AppearPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).appear(payload));
		ClientPlayNetworking.registerGlobalReceiver(MotionPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).motion(payload));
		ClientPlayNetworking.registerGlobalReceiver(VanishPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).vanish(payload));
		ClientPlayNetworking.registerGlobalReceiver(RidePayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).ride(payload));
		ClientTickEvents.START_WORLD_TICK.register(level -> ClientConstructs.of(level).tick());
	}
}
