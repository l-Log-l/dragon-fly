package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.dragonfly.construct.Berth;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstructs;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.world.level.storage.ValueInput;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Игрок входит в игру, а выходил он с корабля: сперва загружается корабль и мир там, где он теперь. */
@Mixin(PrepareSpawnTask.class)
abstract class PrepareSpawnTaskMixin {
	/** Дольше этого корабля не ждать, тиков. */
	@Unique
	private static final int dragonfly$PATIENCE = 600;

	@Shadow
	@Final
	private MinecraftServer server;

	@Unique
	private @Nullable ServerLevel dragonfly$level;
	@Unique
	private @Nullable Berth dragonfly$berth;
	@Unique
	private int dragonfly$waited;

	@ModifyVariable(method = "start", at = @At("STORE"), ordinal = 0)
	private ServerPlayer.SavedPosition dragonfly$aboard(ServerPlayer.SavedPosition saved, @Local Optional<ValueInput> data) {
		Berth berth = data.flatMap(tag -> tag.read(Berth.KEY, Berth.CODEC)).orElse(null);
		ServerLevel level = saved.dimension().map(server::getLevel).orElse(null);
		Frame ship = berth == null || level == null ? null : ServerConstructs.of(level).whereabouts(berth.ship());
		if (ship == null) {
			return saved;
		}
		dragonfly$level = level;
		dragonfly$berth = berth;
		dragonfly$arrived();
		return new ServerPlayer.SavedPosition(saved.dimension(), Optional.of(berth.at(ship)), saved.rotation());
	}

	/** Здесь ли корабль. Каждый вопрос заодно просит его подождать. */
	@Unique
	private boolean dragonfly$arrived() {
		return dragonfly$berth == null || ServerConstructs.of(dragonfly$level).summon(dragonfly$berth.ship(), false) != null
				|| ServerConstructs.of(dragonfly$level).whereabouts(dragonfly$berth.ship()) == null;
	}

	@ModifyReturnValue(method = "tick", at = @At("RETURN"))
	private boolean dragonfly$shipFirst(boolean ready) {
		return (dragonfly$arrived() || ++dragonfly$waited > dragonfly$PATIENCE) && ready;
	}

	@Inject(method = "keepAlive", at = @At("HEAD"))
	private void dragonfly$keepShip(CallbackInfo info) {
		dragonfly$arrived();
	}
}
