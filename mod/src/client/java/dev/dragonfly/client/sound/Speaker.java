package dev.dragonfly.client.sound;

import com.mojang.blaze3d.audio.SoundBuffer;
import dev.dragonfly.DragonFly;
import dev.dragonfly.Tuning;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Отдаёт игре собранные звуки. Для неё это обычные звуки, только запись она находит не в файле, а здесь: с ними работают её
 * громкость, стороны и субтитры. Отзвучавшее забывается. Всё это — в потоке игры.
 */
final class Speaker {
	/** Через столько тиков после своего времени звук уже точно начался. */
	private static final int STARTS = 3;

	private record Playing(SoundInstance sound, Identifier path, SoundBuffer buffer, int from) {
	}

	/** Звук, которого нет ни в одном файле. */
	private static final class Made extends AbstractSoundInstance {
		private final WeighedSoundEvents events;

		Made(String name, @Nullable String subtitle, Identifier made, @Nullable Vec3 at, double volume, double range) {
			super(DragonFly.id(name), SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
			events = new WeighedSoundEvents(identifier, subtitle);
			sound = new Sound(made, ConstantFloat.of(1), ConstantFloat.of(1), 1, Sound.Type.FILE, false, false, Mth.ceil(range));
			this.volume = (float) (volume * Tuning.VOLUME.get());
			if (at == null) {
				relative = true;
				attenuation = Attenuation.NONE;
			} else {
				x = at.x;
				y = at.y;
				z = at.z;
			}
		}

		@Override
		public WeighedSoundEvents resolve(SoundManager sounds) {
			return events;
		}
	}

	private final Map<Identifier, CompletableFuture<SoundBuffer>> made = new HashMap<>();
	private final List<Playing> playing = new ArrayList<>();
	private int time, count;

	int time() {
		return time;
	}

	@Nullable CompletableFuture<SoundBuffer> made(Identifier path) {
		return made.get(path);
	}

	/**
	 * @param bytes запись, 16 бит на отсчёт
	 * @param rate  сколько в ней отсчётов в секунде
	 * @param when  в какой тик ему зазвучать
	 * @param at    где; {@code null} — у самого уха
	 * @param range докуда его слышно, блоков
	 */
	void play(String name, @Nullable String subtitle, ByteBuffer bytes, int rate, int when, @Nullable Vec3 at, double volume, double range) {
		SoundManager sounds = Minecraft.getInstance().getSoundManager();
		Made sound = new Made(name, subtitle, DragonFly.id("made/" + count++), at, volume, range);
		SoundBuffer buffer = new SoundBuffer(bytes, new AudioFormat(rate, 16, 1, true, false));
		Identifier path = sound.getSound().getPath();
		made.put(path, CompletableFuture.completedFuture(buffer));
		int wait = Math.max(when - time, 0);
		if (wait == 0) {
			sounds.play(sound);
		} else {
			sounds.playDelayed(sound, wait);
		}
		playing.add(new Playing(sound, path, buffer, time + wait + STARTS));
	}

	void tick(SoundManager sounds) {
		time++;
		playing.removeIf(one -> {
			if (time < one.from || sounds.isActive(one.sound)) {
				return false;
			}
			one.buffer.discardAlBuffer();
			made.remove(one.path);
			return true;
		});
	}

	/** Звук игры останавливается, и со своими записями она расстаётся тоже. */
	void forget() {
		playing.forEach(one -> one.buffer.discardAlBuffer());
		playing.clear();
		made.clear();
	}
}
