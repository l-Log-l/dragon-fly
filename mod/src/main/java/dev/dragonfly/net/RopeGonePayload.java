package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Верёвки больше нет.
 *
 * @param thread номер нити
 * @param step   после какого шага движка
 * @param part   на какой доле своей длины она разошлась; меньше нуля — её просто не стало: смотали или скрылась из виду
 */
public record RopeGonePayload(int thread, int step, float part) implements CustomPacketPayload {
	public static final Type<RopeGonePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "rope_gone"));
	public static final StreamCodec<ByteBuf, RopeGonePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RopeGonePayload::thread,
			ByteBufCodecs.VAR_INT, RopeGonePayload::step, ByteBufCodecs.FLOAT, RopeGonePayload::part, RopeGonePayload::new);

	@Override
	public Type<RopeGonePayload> type() {
		return TYPE;
	}
}
