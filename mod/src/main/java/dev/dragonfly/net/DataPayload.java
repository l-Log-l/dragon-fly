package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.Optional;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Какой-то мод показывает игрокам, что записал на конструкции.
 *
 * @param data  чьи это данные, см. {@link dev.dragonfly.api.ConstructData}
 * @param value сами данные, как их записал тот мод; пусто — там обычное значение
 */
public record DataPayload(long body, Identifier data, Optional<byte[]> value) implements CustomPacketPayload {
	public static final Type<DataPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "data"));
	public static final StreamCodec<ByteBuf, DataPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, DataPayload::body, Identifier.STREAM_CODEC, DataPayload::data,
			ByteBufCodecs.optional(ByteBufCodecs.BYTE_ARRAY), DataPayload::value, DataPayload::new);

	@Override
	public Type<DataPayload> type() {
		return TYPE;
	}
}
