package dev.dragonfly.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.yard.Yard;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** Коробка, которую игрок отмечает киянкой или клеем: первый угол и, когда отмечен, второй. Хранится в самом предмете. */
public record Corners(ResourceKey<Level> dimension, BlockPos first, Optional<BlockPos> second) {
	public static final Codec<Corners> CODEC = RecordCodecBuilder.create(i -> i.group(
			ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(Corners::dimension),
			BlockPos.CODEC.fieldOf("first").forGetter(Corners::first),
			BlockPos.CODEC.optionalFieldOf("second").forGetter(Corners::second)
	).apply(i, Corners::new));
	public static final StreamCodec<RegistryFriendlyByteBuf, Corners> STREAM_CODEC = StreamCodec.composite(ResourceKey.streamCodec(Registries.DIMENSION), Corners::dimension,
			BlockPos.STREAM_CODEC, Corners::first, ByteBufCodecs.optional(BlockPos.STREAM_CODEC), Corners::second, Corners::new);

	/** Отмеченное этим предметом в этом мире. */
	public static @Nullable Corners of(ItemStack tool, Level level) {
		Corners corners = tool.get(Contents.CORNERS);
		return corners == null || corners.dimension != level.dimension() ? null : corners;
	}

	/** Отмечает ещё один угол. Третий начинает новую коробку, и половиной на конструкции, а половиной в мире она не бывает. */
	static Corners mark(@Nullable Corners known, Level level, BlockPos pos) {
		boolean goesOn = known != null && known.second.isEmpty() && Yard.plot(known.first.getX(), known.first.getZ()) == Yard.plot(pos.getX(), pos.getZ());
		return goesOn ? new Corners(known.dimension, known.first, Optional.of(pos)) : new Corners(level.dimension(), pos, Optional.empty());
	}
}
