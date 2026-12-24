package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventDispatcher;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.vibrations.VibrationSystem;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Шаг, дверь, взрыв слышны и в мире, и на каждом корабле рядом: скалк, страж и катализатор узнают о них, где бы те ни случились. */
@Mixin(GameEventDispatcher.class)
abstract class GameEventDispatcherMixin {
	@Shadow
	@Final
	private ServerLevel level;
	/** Те, кто решает по расстоянию: первым должен узнать ближайший, на каком бы корабле он ни стоял. {@code null} — корабли ни при чём. */
	@Unique
	private @Nullable List<GameEvent.ListenerInfo> dragonfly$heard;
	/** Место, как его назвало само событие: у блока корабля это клетка двора. */
	@Unique
	private @Nullable Vec3 dragonfly$named;

	@Shadow
	protected abstract void handleGameEventMessagesInQueue(List<GameEvent.ListenerInfo> heard);

	@WrapMethod(method = "post")
	private void dragonfly$everywhere(Holder<GameEvent> event, Vec3 at, GameEvent.Context context, Operation<Void> original) {
		// услышавший может ответить своим событием, и оно обойдёт всех само
		List<GameEvent.ListenerInfo> outer = dragonfly$heard;
		Vec3 whence = dragonfly$named;
		try {
			dragonfly$heard = null;
			dragonfly$named = at;
			if (Constructs.of(level).isEmpty()) {
				original.call(event, at, context);
				return;
			}
			List<GameEvent.ListenerInfo> heard = new ArrayList<>();
			Constructs.everywhere(level, at, event.value().notificationRadius(), place -> {
				dragonfly$heard = heard;
				original.call(event, place, context);
			});
			dragonfly$heard = null;
			handleGameEventMessagesInQueue(heard);
		} finally {
			dragonfly$heard = outer;
			dragonfly$named = whence;
		}
	}

	@WrapOperation(method = "post", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gameevent/GameEventDispatcher;handleGameEventMessagesInQueue(Ljava/util/List;)V"))
	private void dragonfly$later(GameEventDispatcher self, List<GameEvent.ListenerInfo> found, Operation<Void> original) {
		if (dragonfly$heard == null) {
			original.call(self, found);
		} else {
			dragonfly$heard.addAll(found);
		}
	}

	/**
	 * Тихоне нужен сам нотный блок, а стражу — место на палубе, а не точка мира, где они были, пока летел звук. Поэтому тот, кто стоит в
	 * мире, узнаёт о дрожи и музыке место так, как его назвало событие.
	 */
	@WrapOperation(
		method = "method_45492",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gameevent/GameEventListener;handleGameEvent(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/Holder;Lnet/minecraft/world/level/gameevent/GameEvent$Context;Lnet/minecraft/world/phys/Vec3;)Z")
	)
	private boolean dragonfly$whence(GameEventListener listener, ServerLevel level, Holder<GameEvent> event, GameEvent.Context context, Vec3 at, Operation<Boolean> original) {
		boolean byName = listener instanceof VibrationSystem.Listener || event.is(GameEvent.JUKEBOX_PLAY) || event.is(GameEvent.JUKEBOX_STOP_PLAY);
		return original.call(listener, level, event, context, byName && dragonfly$named != null && !Yard.contains(at.x) ? dragonfly$named : at);
	}
}
