package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Существо теперь едет с конструкцией {@code host}, 0 — ни с какой.
 *
 * @param fresh игрок только что увидел это существо
 * @param seated оно на чём-то сидит
 */
public record RidePayload(int entity, long host, boolean fresh, boolean seated) implements CustomPacketPayload {
	public static final Type<RidePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "ride"));
	public static final StreamCodec<ByteBuf, RidePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RidePayload::entity, ByteBufCodecs.VAR_LONG,
			RidePayload::host, ByteBufCodecs.BOOL, RidePayload::fresh, ByteBufCodecs.BOOL, RidePayload::seated, RidePayload::new);

	@Override
	public Type<RidePayload> type() {
		return TYPE;
	}
}
