package dev.dragonfly.net;

import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * От игрока, перед обычным пакетом движения: он на конструкции {@code host}.
 *
 * @param at   где у него середина нижнего куба, от нуля конструкции, и поворот, в котором он её видит
 * @param side какая её сторона для него верх, см. {@code Figure}
 */
public record StandPayload(long host, Pose at, byte side) implements CustomPacketPayload {
	public static final Type<StandPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "stand"));
	public static final StreamCodec<ByteBuf, StandPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, StandPayload::host, PoseCodec.POSE, StandPayload::at,
			ByteBufCodecs.BYTE, StandPayload::side, StandPayload::new);

	public StandPayload {
		side = (byte) Math.clamp(side, 0, 5);
	}

	@Override
	public Type<StandPayload> type() {
		return TYPE;
	}
}
