package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Свет новой конструкции сервер ещё считает — или уже дослал. До тех пор она была бы пятнистой, поэтому игрок держит на её месте
 * прежнюю картинку.
 */
public record DuskPayload(long id, boolean on) implements CustomPacketPayload {
	public static final Type<DuskPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "dusk"));
	public static final StreamCodec<ByteBuf, DuskPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, DuskPayload::id, ByteBufCodecs.BOOL, DuskPayload::on, DuskPayload::new);

	@Override
	public Type<DuskPayload> type() {
		return TYPE;
	}
}
