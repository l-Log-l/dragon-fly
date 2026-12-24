package dev.dragonfly.gametest.mixin;

import dev.dragonfly.gametest.client.Wire;
import io.netty.channel.ChannelPipeline;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ConnectionMixin {
	@Shadow
	public abstract PacketFlow getReceiving();

	/** Со стороны игрока, если провод натянут: пакеты там уже разобраны, но до игры ещё не дошли. */
	@Inject(method = "configurePacketHandler", at = @At("TAIL"))
	private void dragonfly$wire(ChannelPipeline pipeline, CallbackInfo info) {
		Wire wire = Wire.stretched;
		if (wire != null && getReceiving() == PacketFlow.CLIENTBOUND) {
			pipeline.addBefore("packet_handler", "dragonfly_wire", wire.strand());
		}
	}
}
