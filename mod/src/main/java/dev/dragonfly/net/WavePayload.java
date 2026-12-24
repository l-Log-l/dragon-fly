package dev.dragonfly.net;

import dev.dragonfly.construct.Wave;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * По конструкции пошла волна.
 *
 * @param age сколько тиков она уже идёт
 */
public record WavePayload(long id, Wave wave, int age) implements CustomPacketPayload {
	public static final Type<WavePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "wave"));
	public static final StreamCodec<ByteBuf, WavePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, WavePayload::id,
			Wave.STREAM_CODEC, WavePayload::wave, ByteBufCodecs.VAR_INT, WavePayload::age, WavePayload::new);

	@Override
	public Type<WavePayload> type() {
		return TYPE;
	}
}
