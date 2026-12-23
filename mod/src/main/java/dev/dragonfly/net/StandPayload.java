package dev.dragonfly.net;

import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * От игрока, перед обычным пакетом движения: он на конструкции {@code host}. В {@code at} — место на ней от её нуля и её поворот,
 * каким его видит игрок.
 */
public record StandPayload(long host, Pose at) implements CustomPacketPayload {
	public static final Type<StandPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "stand"));
	public static final StreamCodec<ByteBuf, StandPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, StandPayload::host, PoseCodec.POSE, StandPayload::at,
			StandPayload::new);

	@Override
	public Type<StandPayload> type() {
		return TYPE;
	}
}
