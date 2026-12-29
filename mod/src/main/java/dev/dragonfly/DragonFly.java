package dev.dragonfly;

import dev.dragonfly.block.BlockTraits;
import dev.dragonfly.block.Materials;
import dev.dragonfly.command.ConstructCommand;
import dev.dragonfly.command.EngineCommand;
import dev.dragonfly.command.SettingCommand;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Tickets;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.GlueItem;
import dev.dragonfly.content.Gluers;
import dev.dragonfly.device.DeviceFiles;
import dev.dragonfly.terrain.Dimensions;
import dev.dragonfly.engine.Engines;
import dev.dragonfly.entity.Recall;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.BeaconPayload;
import dev.dragonfly.net.BlowPayload;
import dev.dragonfly.net.DataPayload;
import dev.dragonfly.net.DuskPayload;
import dev.dragonfly.net.GluePayload;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.GunPayload;
import dev.dragonfly.entity.Standing;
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
import dev.dragonfly.net.RopeTouchPayload;
import dev.dragonfly.net.RubblePayload;
import dev.dragonfly.net.SettingPayload;
import dev.dragonfly.net.SettingsPayload;
import dev.dragonfly.net.StandPayload;
import dev.dragonfly.net.UngluePayload;
import dev.dragonfly.net.VanishPayload;
import dev.dragonfly.net.WavePayload;
import dev.dragonfly.net.WorkPayload;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.yard.Border;
import dev.dragonfly.yard.Yard;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;

public final class DragonFly implements ModInitializer {
	public static final String ID = "dragonfly";

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	@Override
	public void onInitialize() {
		Engines.start(FabricLoader.getInstance().getGameDir().resolve("dragonfly/engine"));
		Tickets.register();
		Tuning.init();
		Contents.register();

		PayloadTypeRegistry.playS2C().register(AppearPayload.TYPE, AppearPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(BeaconPayload.TYPE, BeaconPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(DataPayload.TYPE, DataPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(GluePayload.TYPE, GluePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(GripPayload.TYPE, GripPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(VanishPayload.TYPE, VanishPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(LandPayload.TYPE, LandPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(LiftPayload.TYPE, LiftPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(DuskPayload.TYPE, DuskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(MaterialsPayload.TYPE, MaterialsPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(MotionPayload.TYPE, MotionPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(OpenPayload.TYPE, OpenPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(QuakePayload.TYPE, QuakePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(RubblePayload.TYPE, RubblePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(RidePayload.TYPE, RidePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(RoomsPayload.TYPE, RoomsPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(RopePayload.TYPE, RopePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(RopeGonePayload.TYPE, RopeGonePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SettingsPayload.TYPE, SettingsPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(WavePayload.TYPE, WavePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(WorkPayload.TYPE, WorkPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(StandPayload.TYPE, StandPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(BlowPayload.TYPE, BlowPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(UngluePayload.TYPE, UngluePayload.CODEC);
		PayloadTypeRegistry.playC2S().register(GunPayload.TYPE, GunPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(RopeTouchPayload.TYPE, RopeTouchPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(SettingPayload.TYPE, SettingPayload.CODEC);
		Clerk.register();
		ServerPlayNetworking.registerGlobalReceiver(StandPayload.TYPE, (payload, context) -> ((Standing.Listener) context.player().connection).dragonfly$stand(payload));
		ServerPlayNetworking.registerGlobalReceiver(BlowPayload.TYPE, (payload, context) -> ServerConstructs.of(context.player().level()).walking().struck(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(UngluePayload.TYPE, (payload, context) -> GlueItem.tear(context.player(), payload.patch()));
		ServerPlayNetworking.registerGlobalReceiver(GunPayload.TYPE, (payload, context) -> ServerConstructs.of(context.player().level()).grips().act(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(RopeTouchPayload.TYPE, (payload, context) -> ServerConstructs.of(context.player().level()).rigging().touch(context.player(), payload));
		UseBlockCallback.EVENT.register(GlueItem::press);

		ResourceLoader.get(PackType.SERVER_DATA).registerReloader(id("materials"), new Materials());
		ResourceLoader.get(PackType.SERVER_DATA).registerReloader(id("devices"), new DeviceFiles());
		ResourceLoader.get(PackType.SERVER_DATA).registerReloader(id("dimensions"), new Dimensions());
		CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> {
			Materials.resolve();
			BlockTraits.forget();
			if (!client) {
				DeviceFiles.resolve();
			}
		});
		ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.register((player, joined) -> ServerPlayNetworking.send(player, new MaterialsPayload(Materials.sheets())));
		ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> server.getAllLevels().forEach(level -> ServerConstructs.of(level).refresh()));

		ServerTickEvents.START_WORLD_TICK.register(level -> ServerConstructs.of(level).begin());
		ServerTickEvents.END_WORLD_TICK.register(level -> {
			ServerConstructs.of(level).end();
			Gluers.tick(level);
		});
		ServerPlayConnectionEvents.DISCONNECT.register((connection, server) -> Gluers.forget(connection.player));
		ServerTickEvents.END_SERVER_TICK.register(server -> server.getAllLevels().forEach(level -> ServerConstructs.of(level).start()));
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> Recall.wake(level, entity));
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
			if (Yard.containsChunk(chunk.getPos().x)) {
				Border.light(level, chunk);
			}
		});
		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> ServerConstructs.of(level).unloaded(chunk.getPos()));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> server.getAllLevels().forEach(level -> ServerConstructs.of(level).stop()));
		ServerWorldEvents.UNLOAD.register((server, level) -> ServerConstructs.of(level).close());

		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> {
			EngineCommand.register(dispatcher);
			ConstructCommand.register(dispatcher);
			SettingCommand.register(dispatcher);
		});
	}
}
