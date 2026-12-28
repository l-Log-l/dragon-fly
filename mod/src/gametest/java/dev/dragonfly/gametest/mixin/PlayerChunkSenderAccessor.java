package dev.dragonfly.gametest.mixin;

import net.minecraft.server.network.PlayerChunkSender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PlayerChunkSender.class)
public interface PlayerChunkSenderAccessor {
	/** Сколько порций чанков клиент ещё не разобрал. Больше десяти — и сервер ждёт. */
	@Accessor("unacknowledgedBatches")
	void dragonfly$unread(int batches);
}
