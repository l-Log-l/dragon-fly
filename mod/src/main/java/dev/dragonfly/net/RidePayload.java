package dev.dragonfly.net;

import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import java.util.Optional;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Существо теперь едет с конструкцией {@code host}, 0 — ни с какой.
 *
 * @param fresh  игрок только что увидел это существо
 * @param seated оно на чём-то сидит
 * @param placed это он сам, и его сюда перенесли; а конструкция в тот миг была в этой позе. У игрока её может ещё и не быть
 */
public record RidePayload(int entity, long host, boolean fresh, boolean seated, Optional<Pose> placed) implements CustomPacketPayload {
	public static final Type<RidePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "ride"));
	public static final StreamCodec<ByteBuf, RidePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RidePayload::entity, ByteBufCodecs.VAR_LONG,
			RidePayload::host, ByteBufCodecs.BOOL, RidePayload::fresh, ByteBufCodecs.BOOL, RidePayload::seated, PoseCodec.POSE.apply(ByteBufCodecs::optional),
			RidePayload::placed, RidePayload::new);

	@Override
	public Type<RidePayload> type() {
		return TYPE;
	}
}
