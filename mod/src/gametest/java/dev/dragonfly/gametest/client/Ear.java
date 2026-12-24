package dev.dragonfly.gametest.client;

import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.gametest.mixin.SoundBufferAccessor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.world.phys.Vec3;

/** Слушает игру вместо игрока: запоминает каждый наш звук и сводит их в один файл так, как они звучали бы в ушах. */
final class Ear implements SoundEventListener, AutoCloseable {
	private static final int RATE = 48000, TICK = RATE / 20;

	/** @param tick в каком тике зазвучал; @param far сколько до него блоков; @param side с какой стороны: −1 слева, 1 справа */
	record Sound(String name, int tick, double volume, double range, double far, double side, Vec3 at, short[] data) {
		/** Во сколько раз он ослаб по дороге: так считает игра. */
		double left() {
			return volume * Math.max(1 - far / range, 0);
		}

		/** Каким громким он дошёл, дБ: по самым громким пятидесяти миллисекундам. */
		double decibels() {
			double sum = 0, most = 1e-9;
			for (int i = 0; i < data.length; i++) {
				sum += (double) data[i] * data[i] - (i < TICK ? 0 : (double) data[i - TICK] * data[i - TICK]);
				most = Math.max(most, sum);
			}
			return 20 * Math.log10(left() * Math.sqrt(most / TICK) / 32768 + 1e-9);
		}

		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%s %.0f дБ из %.0f на %.0f", name.substring(name.indexOf('.') + 1), decibels(), far, range);
		}
	}

	final List<Sound> sounds = new ArrayList<>();
	private final ClientGameTestContext context;

	Ear(ClientGameTestContext context) {
		this.context = context;
		context.runOnClient(client -> client.getSoundManager().addListener(this));
	}

	@Override
	public void onPlaySound(SoundInstance sound, WeighedSoundEvents events, float range) {
		String name = sound.getIdentifier().getPath();
		var made = Studio.get().made(sound.getSound().getPath());
		if (made == null) {
			return;
		}
		SoundBufferAccessor buffer = (SoundBufferAccessor) made.join();
		ShortBuffer bytes = Objects.requireNonNull(buffer.getData()).duplicate().order(ByteOrder.nativeOrder()).asShortBuffer();
		int more = Math.round(RATE / buffer.getFormat().getSampleRate());
		short[] data = new short[bytes.remaining() * more];
		for (int i = 0; i < data.length; i++) {
			data[i] = bytes.get(i / more);
		}
		Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
		Vec3 at = new Vec3(sound.getX(), sound.getY(), sound.getZ()), way = at.subtract(camera.position());
		double far = way.length(), turn = Math.toRadians(camera.yRot());
		sounds.add(new Sound(name, Minecraft.getInstance().gui.getGuiTicks(), sound.getVolume(), range, far, far < 0.1 ? 0 : -(way.x * Math.cos(turn) + way.z * Math.sin(turn)) / far, at, data));
	}

	/** Звуки, в имени которых есть это. */
	List<Sound> named(String part) {
		return sounds.stream().filter(sound -> sound.name.contains(part)).toList();
	}

	/** Сводит услышанное в две дорожки: левое ухо и правое. */
	void write(Path file) {
		int first = sounds.stream().mapToInt(Sound::tick).min().orElse(0), last = sounds.stream().mapToInt(sound -> (sound.tick - first) * TICK + sound.data.length).max().orElse(1);
		double[] left = new double[last], right = new double[last];
		for (Sound sound : sounds) {
			double loud = sound.left() / 32768, a = Math.cos((sound.side + 1) * Math.PI / 4), b = Math.sin((sound.side + 1) * Math.PI / 4);
			for (int i = 0, at = (sound.tick - first) * TICK; i < sound.data.length; i++) {
				left[at + i] += sound.data[i] * loud * a;
				right[at + i] += sound.data[i] * loud * b;
			}
		}
		ByteBuffer out = ByteBuffer.allocate(44 + 4 * last).order(ByteOrder.LITTLE_ENDIAN);
		out.put("RIFF".getBytes()).putInt(36 + 4 * last).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 2).putInt(RATE).putInt(4 * RATE).putShort((short) 4).putShort((short) 16)
				.put("data".getBytes()).putInt(4 * last);
		for (int i = 0; i < last; i++) {
			out.putShort((short) (Math.tanh(left[i]) * 32767)).putShort((short) (Math.tanh(right[i]) * 32767));
		}
		try {
			Files.createDirectories(file.getParent());
			Files.write(file, out.array());
		} catch (IOException problem) {
			throw new UncheckedIOException(problem);
		}
	}

	@Override
	public void close() {
		context.runOnClient(client -> client.getSoundManager().removeListener(this));
	}
}
