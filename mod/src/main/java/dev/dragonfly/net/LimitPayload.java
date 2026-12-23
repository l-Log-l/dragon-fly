package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Сколько блоков самое большее спустит киянка: клиенту это нужно для предпросмотра. */
public record LimitPayload(int blocks) implements CustomPacketPayload {
	public static final Type<LimitPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "limit"));
	public static final StreamCodec<ByteBuf, LimitPayload> CODEC = ByteBufCodecs.VAR_INT.map(LimitPayload::new, LimitPayload::blocks);

	@Override
	public Type<LimitPayload> type() {
		return TYPE;
	}
}
