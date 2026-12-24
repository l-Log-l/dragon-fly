package dev.dragonfly.gametest.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerGamePacketListenerImpl.class)
public interface ServerGamePacketListenerImplAccessor {
	/** Сколько раз сервер переставил игрока. */
	@Accessor("awaitingTeleport")
	int dragonfly$teleports();

	/** Куда сервер переставил игрока, пока клиент этого не подтвердил. Не подтвердит за секунду — игра переставит ещё раз. */
	@Accessor("awaitingPositionFromClient")
	Vec3 dragonfly$awaits();
}
