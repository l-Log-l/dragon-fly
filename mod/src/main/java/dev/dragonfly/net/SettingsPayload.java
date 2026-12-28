package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Настройки мира и сервера: все сразу — вошедшему, одна — когда она сменилась. */
public record SettingsPayload(Map<Identifier, String> values) implements CustomPacketPayload {
	public static final Type<SettingsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "settings"));
	public static final StreamCodec<ByteBuf, SettingsPayload> CODEC = ByteBufCodecs.<ByteBuf, Identifier, String, Map<Identifier, String>>map(HashMap::new, Identifier.STREAM_CODEC,
			ByteBufCodecs.stringUtf8(256)).map(SettingsPayload::new, SettingsPayload::values);

	@Override
	public Type<SettingsPayload> type() {
		return TYPE;
	}
}
