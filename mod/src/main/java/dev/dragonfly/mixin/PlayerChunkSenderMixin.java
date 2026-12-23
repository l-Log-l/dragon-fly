package dev.dragonfly.mixin;

import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.yard.Yard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerChunkSender.class)
abstract class PlayerChunkSenderMixin {
	/** Рамки уходят игроку сразу за своими блоками, а не когда он пошевелится: иначе при сборке они бы мигнули. */
	@Inject(method = "sendChunk", at = @At("TAIL"))
	private static void dragonfly$framesFollow(ServerGamePacketListenerImpl connection, ServerLevel level, LevelChunk chunk, CallbackInfo info) {
		if (Yard.containsChunk(chunk.getPos().x)) {
			ServerConstructs.of(level).given(connection.player, chunk.getPos());
		}
	}
}
