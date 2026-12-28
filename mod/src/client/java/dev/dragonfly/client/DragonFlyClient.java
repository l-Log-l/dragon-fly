package dev.dragonfly.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.dragonfly.DragonFly;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.rope.ClientRopes;
import dev.dragonfly.client.rope.RopeHands;
import dev.dragonfly.client.rubble.Rubble;
import dev.dragonfly.client.rubble.RubbleView;
import dev.dragonfly.client.settings.Desk;
import dev.dragonfly.client.settings.SettingsScreen;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.BeaconPayload;
import dev.dragonfly.net.DataPayload;
import dev.dragonfly.net.DuskPayload;
import dev.dragonfly.net.GluePayload;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.LandPayload;
import dev.dragonfly.net.LiftPayload;
import dev.dragonfly.net.MaterialsPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.OpenPayload;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RidePayload;
import dev.dragonfly.net.RoomsPayload;
import dev.dragonfly.net.RopeGonePayload;
import dev.dragonfly.net.RopePayload;
import dev.dragonfly.net.RubblePayload;
import dev.dragonfly.net.VanishPayload;
import dev.dragonfly.net.WavePayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.client.player.ClientPreAttackCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;

public final class DragonFlyClient implements ClientModInitializer {
	/** Раньше остальных решает, новый ли это щелчок. */
	private static final Identifier FIRST = DragonFly.id("first");
	/** Открывает настройки. Сама ни на чём не стоит: свободных клавиш у игры с модами не осталось. */
	private static final KeyMapping SETTINGS = new KeyMapping("key.dragonfly.settings", InputConstants.UNKNOWN.getValue(), GunView.KEYS);

	@Override
	public void onInitializeClient() {
		Desk.register();
		KeyBindingHelper.registerKeyBinding(SETTINGS);
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (SETTINGS.consumeClick()) {
				client.setScreen(new SettingsScreen(null));
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(OpenPayload.TYPE, (payload, context) -> context.client().setScreen(new SettingsScreen(null, payload.section())));
		ClientPlayNetworking.registerGlobalReceiver(AppearPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).appear(payload));
		ClientPlayNetworking.registerGlobalReceiver(LiftPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).lift(payload));
		ClientPlayNetworking.registerGlobalReceiver(DuskPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).dusk(payload));
		ClientPlayNetworking.registerGlobalReceiver(MotionPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).motion(payload));
		ClientPlayNetworking.registerGlobalReceiver(VanishPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).vanish(payload));
		ClientPlayNetworking.registerGlobalReceiver(LandPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).land(payload));
		ClientPlayNetworking.registerGlobalReceiver(RidePayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).ride(payload));
		ClientPlayNetworking.registerGlobalReceiver(DataPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).data(payload));
		ClientPlayNetworking.registerGlobalReceiver(RoomsPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).rooms(payload));
		ClientPlayNetworking.registerGlobalReceiver(BeaconPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).beacon(payload));
		ClientPlayNetworking.registerGlobalReceiver(WavePayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).wave(payload));
		ClientPlayNetworking.registerGlobalReceiver(MaterialsPayload.TYPE, (payload, context) -> {
			// у того, кто играет один, книга с сервером общая
			if (!context.client().hasSingleplayerServer()) {
				Materials.accept(payload.sheets());
				ClientConstructs.of(context.client().level).refresh();
			}
		});
		CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> {
			ClientLevel level = client ? Minecraft.getInstance().level : null;
			if (level != null) {
				ClientConstructs.of(level).refresh();
			}
		});
		ClientTickEvents.START_WORLD_TICK.register(level -> ClientConstructs.of(level).tick());
		ClientTickEvents.END_CLIENT_TICK.register(Preview.get()::tick);

		Quakes quakes = Quakes.get();
		ClientPlayNetworking.registerGlobalReceiver(QuakePayload.TYPE, (payload, context) -> quakes.await(payload.step(), () -> quakes.strike(context.client(), payload)));
		ClientPlayNetworking.registerGlobalReceiver(RubblePayload.TYPE, (payload, context) -> quakes.await(payload.step(), () -> quakes.scatter(context.client(), payload)));
		ClientTickEvents.END_CLIENT_TICK.register(quakes::tick);
		ClientTickEvents.END_CLIENT_TICK.register(Rubble::tick);
		ClientTickEvents.END_CLIENT_TICK.register(Studio.get()::tick);
		WorldRenderEvents.AFTER_ENTITIES.register(context -> RubbleView.solid(Rubble.of(Minecraft.getInstance().level), context.consumers(), context.worldState().cameraRenderState.pos, part()));
		WorldRenderEvents.END_MAIN.register(context -> RubbleView.clear(Rubble.of(Minecraft.getInstance().level), context.worldState(), part()));

		ClientRopes ropes = ClientRopes.get();
		RopeHands hands = RopeHands.get();
		ClientPlayNetworking.registerGlobalReceiver(RopePayload.TYPE, (payload, context) -> ropes.hear(context.client().level, payload));
		ClientPlayNetworking.registerGlobalReceiver(RopeGonePayload.TYPE, (payload, context) -> ropes.hear(context.client().level, payload));
		ClientTickEvents.END_CLIENT_TICK.register(ropes::tick);
		ClientTickEvents.END_CLIENT_TICK.register(hands::tick);
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			CameraRenderState camera = context.worldState().cameraRenderState;
			ropes.draw(context.consumers(), camera.pos, camera.orientation.transform(new Vector3f(0, 0, -1)), part(), pixel());
		});
		ClientPreAttackCallback.EVENT.register(hands::hit);

		GlueView glue = GlueView.get();
		ClientPlayNetworking.registerGlobalReceiver(GluePayload.TYPE, (payload, context) -> glue.show(context.client().level, payload.patches()));
		ClientTickEvents.END_CLIENT_TICK.register(glue::tick);
		WorldRenderEvents.END_MAIN.register(context -> glue.draw(Minecraft.getInstance(), context.worldState().cameraRenderState.pos));
		ClientPreAttackCallback.EVENT.register(glue::hit);
		UseBlockCallback.EVENT.addPhaseOrdering(FIRST, Event.DEFAULT_PHASE);
		UseBlockCallback.EVENT.register(FIRST, (player, level, hand, hit) -> glue.press(player, level, hand));

		GunView gun = GunView.get();
		KeyBindingHelper.registerKeyBinding(GunView.TURN);
		ClientPlayNetworking.registerGlobalReceiver(GripPayload.TYPE, (payload, context) -> ClientConstructs.of(context.client().level).grip(payload));
		ClientTickEvents.END_CLIENT_TICK.register(gun::tick);
		// шейдер-пак рисует луч как маяк, а маяки — это ещё до всего прозрачного
		WorldRenderEvents.AFTER_ENTITIES.register(context -> {
			if (ShaderPack.on()) {
				gun.draw(Minecraft.getInstance(), context.worldState().cameraRenderState);
			}
		});
		WorldRenderEvents.END_MAIN.register(context -> {
			if (!ShaderPack.on()) {
				gun.draw(Minecraft.getInstance(), context.worldState().cameraRenderState);
			}
		});
		ClientPreAttackCallback.EVENT.register(gun::hit);
		UseItemCallback.EVENT.register((player, level, hand) -> gun.wonder(player, hand));
	}

	private static float part() {
		return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
	}

	/** Сколько блоков закрывает точка экрана, если до неё блок. */
	private static double pixel() {
		Minecraft client = Minecraft.getInstance();
		return 2 * Math.tan(Math.toRadians(client.options.fov().get()) / 2) / client.getWindow().getHeight();
	}
}
