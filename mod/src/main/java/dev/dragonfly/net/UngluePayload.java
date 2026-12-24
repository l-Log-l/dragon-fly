package dev.dragonfly.net;

import dev.dragonfly.construct.Patch;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** От игрока: он сорвал клей с этой области. Какая она под прицелом, знает он сам: он её и видит. */
public record UngluePayload(Patch patch) implements CustomPacketPayload {
	public static final Type<UngluePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "unglue"));
	public static final StreamCodec<ByteBuf, UngluePayload> CODEC = Patch.STREAM_CODEC.map(UngluePayload::new, UngluePayload::patch);

	@Override
	public Type<UngluePayload> type() {
		return TYPE;
	}
}
