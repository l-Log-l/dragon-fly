package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Существо теперь едет с конструкцией {@code host}, 0 — ни с какой. {@code fresh} — игрок только что увидел это существо. */
public record RidePayload(int entity, long host, boolean fresh) implements CustomPacketPayload {
	public static final Type<RidePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "ride"));
	public static final StreamCodec<ByteBuf, RidePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RidePayload::entity, ByteBufCodecs.VAR_LONG,
			RidePayload::host, ByteBufCodecs.BOOL, RidePayload::fresh, RidePayload::new);

	@Override
	public Type<RidePayload> type() {
		return TYPE;
	}
}
