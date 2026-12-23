package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Конструкции больше нет или она слишком далеко. */
public record VanishPayload(long id) implements CustomPacketPayload {
	public static final Type<VanishPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "vanish"));
	public static final StreamCodec<ByteBuf, VanishPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, VanishPayload::id, VanishPayload::new);

	@Override
	public Type<VanishPayload> type() {
		return TYPE;
	}
}
