package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.ConstructData;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Описание данных, которые мод хранит на конструкциях. Сами они — в {@link Satchel}. */
public final class Datum<T> implements ConstructData<T> {
	/** Все, какие есть: по номеру их узнаёт игрок, и по ним же видно, что достанется куску. */
	private static final Map<Identifier, Datum<?>> KNOWN = new ConcurrentHashMap<>();

	private final Identifier id;
	final Codec<T> codec;
	private final @Nullable T usual;
	@Nullable StreamCodec<? super RegistryFriendlyByteBuf, T> stream;
	private boolean inherited;

	private Datum(Identifier id, Codec<T> codec, @Nullable T usual) {
		this.id = id;
		this.codec = codec;
		this.usual = usual;
	}

	public static <T> Datum<T> create(Identifier id, Codec<T> codec, @Nullable T usual) {
		Datum<T> datum = new Datum<>(Objects.requireNonNull(id), Objects.requireNonNull(codec), usual);
		if (KNOWN.putIfAbsent(id, datum) != null) {
			throw new IllegalStateException("Данные " + id + " уже описаны: описание одно на всех, в поле static final");
		}
		return datum;
	}

	/** {@code null} — такого мода нет, или на диске вместо имени что-то испорченное. */
	static @Nullable Datum<?> of(@Nullable Identifier id) {
		return id == null ? null : KNOWN.get(id);
	}

	/** Что достаётся куску от целого. */
	static Iterable<Datum<?>> legacy() {
		return KNOWN.values().stream().filter(datum -> datum.inherited)::iterator;
	}

	@Override
	public ConstructData<T> shown(StreamCodec<? super RegistryFriendlyByteBuf, T> codec) {
		stream = Objects.requireNonNull(codec);
		return this;
	}

	@Override
	public ConstructData<T> inherited() {
		inherited = true;
		return this;
	}

	@Override
	public Identifier id() {
		return id;
	}

	@Override
	public @Nullable T usual() {
		return usual;
	}

	@Override
	public String toString() {
		return "ConstructData[" + id + "]";
	}
}
