package dev.dragonfly.net;

import dev.dragonfly.construct.Works;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Какие устройства конструкции стали работать иначе и с какой теперь силой. */
public record WorkPayload(long body, List<Work> works) implements CustomPacketPayload {
	public record Work(long cell, int slot, float force) {
		static final StreamCodec<ByteBuf, Work> CODEC = StreamCodec.composite(ByteBufCodecs.LONG, Work::cell, ByteBufCodecs.VAR_INT, Work::slot, ByteBufCodecs.FLOAT, Work::force, Work::new);
	}

	public static final Type<WorkPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "work"));
	public static final StreamCodec<ByteBuf, WorkPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, WorkPayload::body, Work.CODEC.apply(ByteBufCodecs.list()),
			WorkPayload::works, WorkPayload::new);

	public static WorkPayload of(long body, Object2FloatMap<Works.Place> forces) {
		return new WorkPayload(body, forces.object2FloatEntrySet().stream().map(one -> new Work(one.getKey().cell(), one.getKey().slot(), one.getFloatValue())).toList());
	}

	@Override
	public Type<WorkPayload> type() {
		return TYPE;
	}
}
