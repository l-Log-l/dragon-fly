package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.function.IntFunction;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ByIdMap;
import net.minecraft.world.phys.Vec3;

/**
 * Игрок что-то сделал с верёвкой под прицелом.
 *
 * @param thread номер нити
 * @param at     за какое место, в мире: как она висит на самом деле, знает только он
 */
public record RopeTouchPayload(Act act, int thread, Vec3 at) implements CustomPacketPayload {
	public enum Act {
		/** Отвязал ближний конец и взял его в руку. */
		TAKE,
		/** Тянет на себя — или отпускает. Пока кнопка нажата, повторяется. */
		HAUL, SLACK,
		CUT;

		private static final IntFunction<Act> BY_ID = ByIdMap.continuous(Act::ordinal, values(), ByIdMap.OutOfBoundsStrategy.ZERO);
	}

	public static final Type<RopeTouchPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "rope_touch"));
	public static final StreamCodec<ByteBuf, RopeTouchPayload> CODEC = StreamCodec.composite(ByteBufCodecs.idMapper(Act.BY_ID, Act::ordinal), RopeTouchPayload::act,
			ByteBufCodecs.VAR_INT, RopeTouchPayload::thread, Vec3.STREAM_CODEC, RopeTouchPayload::at, RopeTouchPayload::new);

	@Override
	public Type<RopeTouchPayload> type() {
		return TYPE;
	}
}
