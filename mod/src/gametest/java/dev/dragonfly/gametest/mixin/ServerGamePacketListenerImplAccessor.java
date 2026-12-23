package dev.dragonfly.gametest.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerImplAccessor {
	/** Сколько раз сервер переставил игрока. */
	@Accessor("awaitingTeleport")
	int dragonfly$teleports();
}
