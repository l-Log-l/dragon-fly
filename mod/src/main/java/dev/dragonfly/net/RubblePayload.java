package dev.dragonfly.net;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Что рядом за этот тик разлетелось на осколки.
 *
 * @param step на каком шаге движка
 * @param each сколько таких же блоков стоит за каждым из названных: в большом крушении всех не перечесть
 */
public record RubblePayload(int step, List<Piece> pieces, int each) implements CustomPacketPayload {
	/**
	 * @param pos   где он стоял, в мире или во дворе
	 * @param speed с какой скоростью в него врезались, блоков/с; рассыпался сам — 0
	 */
	public record Piece(BlockPos pos, BlockState what, int speed) {
		static final StreamCodec<RegistryFriendlyByteBuf, Piece> CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, Piece::pos, QuakePayload.STATE, Piece::what,
				ByteBufCodecs.VAR_INT, Piece::speed, Piece::new);
	}

	public static final Type<RubblePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "rubble"));
	public static final StreamCodec<RegistryFriendlyByteBuf, RubblePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RubblePayload::step,
			Piece.CODEC.apply(ByteBufCodecs.list()), RubblePayload::pieces, ByteBufCodecs.VAR_INT, RubblePayload::each, RubblePayload::new);

	@Override
	public Type<RubblePayload> type() {
		return TYPE;
	}
}
