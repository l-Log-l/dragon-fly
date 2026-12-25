package dev.dragonfly.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/**
 * Рядом что-то ударилось. Насколько громко это и трясёт ли, у себя решает каждый игрок: он стоит в своём месте.
 *
 * @param step   на каком шаге движка: показывают корабли с опозданием, и удару надо дождаться своего
 * @param at     где
 * @param normal от того, обо что ударилось
 * @param energy сколько энергии отнял удар, Дж
 * @param mass   сколько при этом остановилось, кг
 * @param ground обо что ударилось
 * @param fallen что ударилось
 * @param body   и чьё оно: номер конструкции или 0
 */
public record QuakePayload(int step, Vec3 at, Vector3fc normal, float energy, float mass, BlockState ground, BlockState fallen, long body) implements CustomPacketPayload {
	public static final Type<QuakePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "quake"));
	static final StreamCodec<RegistryFriendlyByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY).cast();
	public static final StreamCodec<RegistryFriendlyByteBuf, QuakePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, QuakePayload::step, Vec3.STREAM_CODEC, QuakePayload::at,
			ByteBufCodecs.VECTOR3F, QuakePayload::normal, ByteBufCodecs.FLOAT, QuakePayload::energy, ByteBufCodecs.FLOAT, QuakePayload::mass,
			STATE, QuakePayload::ground, STATE, QuakePayload::fallen, ByteBufCodecs.VAR_LONG, QuakePayload::body, QuakePayload::new);

	@Override
	public Type<QuakePayload> type() {
		return TYPE;
	}
}
