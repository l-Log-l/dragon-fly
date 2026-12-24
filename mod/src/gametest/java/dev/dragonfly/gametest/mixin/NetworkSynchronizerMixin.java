package dev.dragonfly.gametest.mixin;

import com.google.common.collect.ConcurrentHashMultiset;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import net.fabricmc.fabric.impl.client.gametest.threading.NetworkSynchronizer;
import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Проверки с окном ждут, пока дойдут пакеты. Пакет, дошедший между вопросом «всё ли пришло» и самим ожиданием, их уже не разбудит: они
 * прождут десять секунд и остановят сервер. Поэтому здесь ждут понемногу и переспрашивают.
 */
@Mixin(value = NetworkSynchronizer.class, remap = false)
abstract class NetworkSynchronizerMixin {
	@Shadow
	@Final
	private AtomicInteger inFlightPackets;
	@Shadow
	@Final
	private ConcurrentHashMultiset<?> mainThreadPacketHandlers;

	@WrapOperation(method = "waitForPacketHandlers", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/locks/Condition;await(JLjava/util/concurrent/TimeUnit;)Z"))
	private boolean dragonfly$askAgain(Condition more, long time, TimeUnit unit, Operation<Boolean> original) {
		for (long until = System.nanoTime() + unit.toNanos(time); System.nanoTime() < until; ) {
			if ((Object) this == NetworkSynchronizer.CLIENTBOUND && !ThreadingImpl.isServerRunning && Minecraft.getInstance().getConnection() == null) {
				// последнее, что послал уже остановленный сервер, не придёт никогда
				inFlightPackets.set(0);
				return true;
			}
			if (original.call(more, 5L, TimeUnit.MILLISECONDS) || inFlightPackets.get() == 0 || !mainThreadPacketHandlers.isEmpty()) {
				return true;
			}
		}
		return false;
	}
}
