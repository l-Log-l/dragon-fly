package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * Кто держит конструкцию грави-пушкой и не закреплена ли она.
 *
 * @param holder  номер игрока; {@link #NOBODY} — никто
 * @param at      за какую точку, от её нуля
 * @param weight  сколько она весит, кг
 * @param refused ответ тому, кто хотел её взять: нельзя
 */
public record GripPayload(long body, int holder, Vec3 at, float weight, boolean pinned, boolean refused) implements CustomPacketPayload {
	public static final int NOBODY = -1;
	public static final Type<GripPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "grip"));
	public static final StreamCodec<ByteBuf, GripPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, GripPayload::body, ByteBufCodecs.VAR_INT, GripPayload::holder,
			Vec3.STREAM_CODEC, GripPayload::at, ByteBufCodecs.FLOAT, GripPayload::weight, ByteBufCodecs.BOOL, GripPayload::pinned, ByteBufCodecs.BOOL, GripPayload::refused, GripPayload::new);

	@Override
	public Type<GripPayload> type() {
		return TYPE;
	}
}
