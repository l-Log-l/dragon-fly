package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Игрок меняет настройку мира или сервера. Можно ли ему, решает сервер. */
public record SettingPayload(Identifier id, String value) implements CustomPacketPayload {
	public static final Type<SettingPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "setting"));
	public static final StreamCodec<ByteBuf, SettingPayload> CODEC = StreamCodec.composite(Identifier.STREAM_CODEC, SettingPayload::id, ByteBufCodecs.stringUtf8(256),
			SettingPayload::value, SettingPayload::new);

	@Override
	public Type<SettingPayload> type() {
		return TYPE;
	}
}
