package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Rotation;

/**
 * Конструкция стала блоками мира. Сами блоки игрок уже получил обычными пакетами.
 *
 * @param turn на сколько четвертей повернулись её блоки
 * @param to   где теперь блок, который был её нулём
 */
public record LandPayload(long id, Rotation turn, BlockPos to) implements CustomPacketPayload {
	public static final Type<LandPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "land"));
	public static final StreamCodec<ByteBuf, LandPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, LandPayload::id, Rotation.STREAM_CODEC, LandPayload::turn,
			BlockPos.STREAM_CODEC, LandPayload::to, LandPayload::new);

	@Override
	public Type<LandPayload> type() {
		return TYPE;
	}
}
