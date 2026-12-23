package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * От игрока: его самого или транспорт под ним ударила стена конструкции {@code body}, а 0 — скала, на которую его вынесло.
 *
 * @param normal от стены к игроку
 * @param closing как быстро они сближались, блоков за тик
 * @param flew несло игрока, а не стену
 */
public record BlowPayload(long body, Vec3 normal, float closing, boolean flew) implements CustomPacketPayload {
	public static final Type<BlowPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "blow"));
	public static final StreamCodec<ByteBuf, BlowPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, BlowPayload::body, Vec3.STREAM_CODEC, BlowPayload::normal,
			ByteBufCodecs.FLOAT, BlowPayload::closing, ByteBufCodecs.BOOL, BlowPayload::flew, BlowPayload::new);

	@Override
	public Type<BlowPayload> type() {
		return TYPE;
	}
}
