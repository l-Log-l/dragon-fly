package dev.dragonfly.net;

import dev.dragonfly.construct.Patch;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Блоки мира из этой коробки стали конструкцией. Приходит раньше вестей о том, что их там больше нет: игрок придержит прежнюю картинку,
 * пока не готова её.
 */
public record LiftPayload(long id, Patch box) implements CustomPacketPayload {
	public static final Type<LiftPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "lift"));
	public static final StreamCodec<ByteBuf, LiftPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, LiftPayload::id, Patch.STREAM_CODEC, LiftPayload::box,
			LiftPayload::new);

	@Override
	public Type<LiftPayload> type() {
		return TYPE;
	}
}
