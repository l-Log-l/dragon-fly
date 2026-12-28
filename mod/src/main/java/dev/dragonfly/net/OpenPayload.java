package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Открой настройки на этом разделе: игрок попросил об этом командой. */
public record OpenPayload(Identifier section) implements CustomPacketPayload {
	public static final Type<OpenPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "open"));
	public static final StreamCodec<ByteBuf, OpenPayload> CODEC = Identifier.STREAM_CODEC.map(OpenPayload::new, OpenPayload::section);

	@Override
	public Type<OpenPayload> type() {
		return TYPE;
	}
}
