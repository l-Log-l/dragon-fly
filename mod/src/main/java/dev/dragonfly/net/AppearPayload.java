package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Игрок теперь видит конструкцию. Следом обычными пакетами придут её чанки, их {@code chunks}.
 *
 * @param uuid   её постоянный номер
 * @param motion где она на шаге {@code step} и как летит: кто на ней, тот с первого же мига летит с ней вместе
 * @param from   от какой конструкции она в этот миг отвалилась; 0 — ни от какой
 */
public record AppearPayload(UUID uuid, int plot, int step, int chunks, MotionPayload.Motion motion, long from) implements CustomPacketPayload {
	public static final Type<AppearPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "appear"));
	public static final StreamCodec<ByteBuf, AppearPayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC, AppearPayload::uuid, ByteBufCodecs.VAR_INT,
			AppearPayload::plot, ByteBufCodecs.VAR_INT, AppearPayload::step, ByteBufCodecs.VAR_INT, AppearPayload::chunks, MotionPayload.Motion.CODEC, AppearPayload::motion, ByteBufCodecs.VAR_LONG, AppearPayload::from,
			AppearPayload::new);

	@Override
	public Type<AppearPayload> type() {
		return TYPE;
	}
}
