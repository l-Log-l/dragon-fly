package dev.dragonfly.net;

import dev.dragonfly.construct.Patch;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Все склеенные области, которые сейчас видит игрок с клеем в руке: и в мире, и на конструкциях. */
public record GluePayload(List<Patch> patches) implements CustomPacketPayload {
	public static final Type<GluePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "glue"));
	public static final StreamCodec<ByteBuf, GluePayload> CODEC = Patch.STREAM_CODEC.apply(ByteBufCodecs.list()).map(GluePayload::new, GluePayload::patches);

	@Override
	public Type<GluePayload> type() {
		return TYPE;
	}
}
