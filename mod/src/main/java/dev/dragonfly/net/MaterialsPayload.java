package dev.dragonfly.net;

import dev.dragonfly.block.Materials;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Из чего на этом сервере сделаны блоки. Метки игрок получает от самой игры, поэтому по блокам материалы он раскладывает сам. */
public record MaterialsPayload(List<Materials.Sheet> sheets) implements CustomPacketPayload {
	public static final Type<MaterialsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "materials"));
	public static final StreamCodec<ByteBuf, MaterialsPayload> CODEC = ByteBufCodecs.fromCodec(Materials.Sheet.CODEC).apply(ByteBufCodecs.list())
			.map(MaterialsPayload::new, MaterialsPayload::sheets);

	@Override
	public Type<MaterialsPayload> type() {
		return TYPE;
	}
}
