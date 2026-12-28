package dev.dragonfly.client;

import dev.dragonfly.Tuning;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;

/**
 * Гул грави-пушки. Это гул маяка, только выше: он сам нарастает и сам стихает, поэтому каждый следующий начинается, пока ещё слышно
 * прежний. Чем сильнее натянут луч, тем он громче и выше.
 */
final class Hum extends AbstractTickableSoundInstance {
	/** Через столько тиков начинается следующий. */
	static final int EVERY = 40;
	/** За столько тиков он стихает, когда отпустили. */
	private static final float FADES = 6;

	private final GunView.Hold hold;
	private float left = 1;

	Hum(GunView.Hold hold) {
		super(SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, hold.player.getRandom());
		this.hold = hold;
		follow();
		pitch = high();
	}

	private float high() {
		return 1.35f + 0.5f * (float) hold.strain;
	}

	private void follow() {
		x = hold.player.getX();
		y = hold.player.getEyeY();
		z = hold.player.getZ();
		volume = left * (0.55f + 0.45f * (float) hold.strain) * Tuning.VOLUME.get().floatValue();
	}

	@Override
	public void tick() {
		if (hold.over || hold.player.isRemoved()) {
			left -= 1 / FADES;
			if (left <= 0) {
				stop();
			}
		}
		pitch = Mth.lerp(0.2f, pitch, high());
		follow();
	}
}
