package dev.dragonfly.gametest.mixin;

import com.mojang.blaze3d.audio.SoundBuffer;
import java.nio.ByteBuffer;
import javax.sound.sampled.AudioFormat;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SoundBuffer.class)
public interface SoundBufferAccessor {
	@Accessor
	@Nullable ByteBuffer getData();

	@Accessor
	AudioFormat getFormat();
}
