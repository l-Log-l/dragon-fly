package dev.dragonfly.client;

import dev.dragonfly.Tuning;
import dev.dragonfly.construct.Wave;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Как звучит {@link Ripple волна}: блоки, до которых она дошла, щёлкают так же, как когда их ставят, — по звуку слышно, из чего корабль, —
 * всё выше и выше, а в конце он весь глухо садится на место.
 */
final class Chime {
	/** Больше щелчков за волну не бывает, а чаще этого они сливаются в шум, с. */
	private static final int MOST = 24;
	private static final double OFTEN = 0.045;
	/** Больше клеток не перебирает: у большого корабля хватит и каждой десятой. */
	private static final int LOOKS = 1 << 18;

	private record Note(BlockPos cell, SoundType sound) {
	}

	private final ClientConstruct construct;
	private final Ripple ripple;
	/** Первый и последний щелчок, с. */
	private final double length;
	private final Note[] notes;
	private int next;
	private boolean over;

	Chime(ClientConstruct construct, Ripple ripple) {
		this.construct = construct;
		this.ripple = ripple;
		length = ripple.wave.spread() + Wave.JITTER;
		notes = new Note[Mth.clamp((int) (length / OFTEN), 1, MOST)];
	}

	/** Выбирает, каким блокам звучать: по одному наугад на каждый отрезок времени. */
	private void compose() {
		int[] met = new int[notes.length], left = {0};
		RandomSource random = construct.level().getRandom();
		int[] sections = {0};
		construct.blocks((at, section) -> sections[0]++);
		int stride = Math.max(1, sections[0] * 4096 / LOOKS) | 1;
		construct.blocks((at, section) -> {
			for (int i = left[0]; i < 4096; i += stride) {
				BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
				if (state.isAir() || state.liquid()) {
					continue;
				}
				int x = at.minBlockX() + (i & 15), y = at.minBlockY() + (i >> 8), z = at.minBlockZ() + (i >> 4 & 15);
				int when = Math.min((int) (ripple.delay(x, y, z, Direction.UP.ordinal()) / length * notes.length), notes.length - 1);
				if (random.nextInt(++met[when]) == 0) {
					notes[when] = new Note(new BlockPos(x, y, z), state.getSoundType());
				}
			}
			left[0] = random.nextInt(stride);
		});
	}

	/** Прошло столько секунд волны: играет всё, чему пора. */
	void play(double time) {
		if (time <= 0 || over) {
			return;
		}
		if (next == 0) {
			compose();
		}
		// с опоздания не догоняет: десяток щелчков разом — это уже грохот
		while (next < notes.length && (next + 2.0) / notes.length * length < time) {
			next++;
		}
		if (next < notes.length && (double) next / notes.length * length <= time) {
			Note note = notes[next];
			if (note != null) {
				float high = 0.7f + 0.6f * (ripple.wave.landing() ? notes.length - next : next) / notes.length;
				play(note.cell, note.sound.getPlaceSound(), (note.sound.getVolume() + 1) / 4, note.sound.getPitch() * high);
			}
			next++;
		}
		if (time >= length + Wave.HOP) {
			over = true;
			play(BlockPos.containing(ripple.heart), SoundEvents.HEAVY_CORE_PLACE, 0.9f, 0.55f);
		}
	}

	private void play(BlockPos cell, SoundEvent sound, float volume, float pitch) {
		Vec3 at = construct.frame().out(cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5);
		construct.level().playLocalSound(at.x, at.y, at.z, sound, SoundSource.BLOCKS, (float) (volume * Tuning.VOLUME.get()), pitch, false);
	}
}
