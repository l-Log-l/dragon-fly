package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Где корабль, которого игрок не видит, а его компас — помнит.
 *
 * @param yard  клетка двора, на которую смотрит компас
 * @param world где она сейчас в мире; пусто — её больше нет
 */
public record BeaconPayload(BlockPos yard, Optional<BlockPos> world) implements CustomPacketPayload {
	public static final Type<BeaconPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "beacon"));
	public static final StreamCodec<ByteBuf, BeaconPayload> CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, BeaconPayload::yard,
			BlockPos.STREAM_CODEC.apply(ByteBufCodecs::optional), BeaconPayload::world, BeaconPayload::new);

	@Override
	public Type<BeaconPayload> type() {
		return TYPE;
	}
}
