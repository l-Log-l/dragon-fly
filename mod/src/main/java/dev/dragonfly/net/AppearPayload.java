package dev.dragonfly.net;

import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Игрок теперь видит конструкцию; её поза — на шаге {@code step}. Следом обычными пакетами придут её чанки, их {@code chunks}.
 *
 * @param from от какой конструкции она в этот миг отвалилась; 0 — ни от какой
 */
public record AppearPayload(long id, int plot, int step, int chunks, Pose pose, long from) implements CustomPacketPayload {
	public static final Type<AppearPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "appear"));
	public static final StreamCodec<ByteBuf, AppearPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, AppearPayload::id, ByteBufCodecs.VAR_INT,
			AppearPayload::plot, ByteBufCodecs.VAR_INT, AppearPayload::step, ByteBufCodecs.VAR_INT, AppearPayload::chunks, PoseCodec.POSE, AppearPayload::pose,
			ByteBufCodecs.VAR_LONG, AppearPayload::from, AppearPayload::new);

	@Override
	public Type<AppearPayload> type() {
		return TYPE;
	}
}
