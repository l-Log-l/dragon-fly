package dev.dragonfly.client.mixin;

import dev.dragonfly.client.Rain;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.state.WeatherRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WeatherRenderState.class)
abstract class WeatherRenderStateMixin implements Rain.State {
	@Unique
	private final List<Rain.Column> dragonfly$rain = new ArrayList<>();
	@Unique
	private final List<Rain.Column> dragonfly$snow = new ArrayList<>();

	@Override
	public List<Rain.Column> dragonfly$rain() {
		return dragonfly$rain;
	}

	@Override
	public List<Rain.Column> dragonfly$snow() {
		return dragonfly$snow;
	}

	@Inject(method = "reset", at = @At("RETURN"))
	private void dragonfly$reset(CallbackInfo info) {
		dragonfly$rain.clear();
		dragonfly$snow.clear();
	}
}
