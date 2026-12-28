package dev.dragonfly.construct;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.dragonfly.net.DataPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Что моды записали на конструкции. С диска читается, когда спросят. Чьего мода больше нет или что не прочесть, хранится как есть: мод
 * вернётся — вернутся и данные. Чужая ошибка здесь — только запись в журнале: из-за одних данных не пропадать же всем кораблям.
 */
final class Satchel {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/api");
	/** Больше за раз игроку не послать, байт. */
	private static final int MOST = 1 << 19;

	private final RegistryAccess registries;
	private final Map<Datum<?>, Object> values = new HashMap<>();
	/** Ещё не прочитанное. */
	private CompoundTag raw = new CompoundTag();
	/** Что прочесть не вышло. */
	private final Set<Datum<?>> illegible = new HashSet<>();
	/** Что сменилось, а игроки об этом ещё не знают. */
	private final Set<Datum<?>> fresh = new HashSet<>();

	Satchel(RegistryAccess registries) {
		this.registries = registries;
	}

	@SuppressWarnings("unchecked")
	<T> @Nullable T get(Datum<T> datum) {
		Object known = values.get(datum);
		if (known != null) {
			return (T) known;
		}
		Tag tag = raw.get(datum.id().toString());
		if (tag == null || illegible.contains(datum)) {
			return datum.usual();
		}
		T read = attempt("прочесть", datum, () -> datum.codec.parse(ops(), tag));
		if (read == null) {
			illegible.add(datum);
			return datum.usual();
		}
		raw.remove(datum.id().toString());
		values.put(datum, read);
		return read;
	}

	<T> void set(Datum<T> datum, @Nullable T value) {
		if (Objects.equals(get(datum), value) && !illegible.contains(datum)) {
			return;
		}
		if (Objects.equals(value, datum.usual())) {
			values.remove(datum);
		} else {
			values.put(datum, Objects.requireNonNull(value, () -> datum + ": записать null можно, только если это обычное значение"));
		}
		raw.remove(datum.id().toString());
		illegible.remove(datum);
		if (datum.stream != null) {
			fresh.add(datum);
		}
	}

	/** Отломился кусок: ему достаётся своя доля. */
	void share(Satchel piece) {
		for (Datum<?> datum : Datum.legacy()) {
			share(datum, piece);
		}
	}

	private <T> void share(Datum<T> datum, Satchel piece) {
		piece.set(datum, get(datum));
	}

	// диск

	void load(CompoundTag saved) {
		raw = saved.copy();
	}

	CompoundTag save() {
		CompoundTag all = raw.copy();
		values.keySet().forEach(datum -> save(datum, all));
		return all;
	}

	private <T> void save(Datum<T> datum, CompoundTag into) {
		Tag tag = attempt("записать", datum, () -> datum.codec.encodeStart(ops(), get(datum)));
		if (tag != null) {
			into.put(datum.id().toString(), tag);
		}
	}

	private DynamicOps<Tag> ops() {
		return registries.createSerializationContext(NbtOps.INSTANCE);
	}

	private static <R> @Nullable R attempt(String what, Datum<?> datum, Supplier<DataResult<R>> work) {
		try {
			DataResult<R> done = work.get();
			if (done.result().isPresent()) {
				return done.result().get();
			}
			LOG.error("Не вышло {} данные {}: {}", what, datum.id(), done.error().map(DataResult.Error::message).orElse(""));
		} catch (RuntimeException | LinkageError fault) {
			LOG.error("Не вышло {} данные {}", what, datum.id(), fault);
		}
		return null;
	}

	// сеть

	/** Что рассказать тому, кто видит её впервые. */
	List<DataPayload> all(long body) {
		// непрочитанное тоже чьё-то: сперва разобрать, что в нём показывают
		for (String key : List.copyOf(raw.keySet())) {
			Datum<?> datum = Datum.of(Identifier.tryParse(key));
			if (datum != null && datum.stream != null) {
				get(datum);
			}
		}
		return values.keySet().stream().filter(datum -> datum.stream != null).map(datum -> message(body, datum)).filter(Objects::nonNull).toList();
	}

	/** Что сменилось с прошлого раза. */
	List<DataPayload> news(long body) {
		if (fresh.isEmpty()) {
			return List.of();
		}
		List<DataPayload> news = fresh.stream().map(datum -> message(body, datum)).filter(Objects::nonNull).toList();
		fresh.clear();
		return news;
	}

	private <T> @Nullable DataPayload message(long body, Datum<T> datum) {
		T value = get(datum);
		if (Objects.equals(value, datum.usual())) {
			return new DataPayload(body, datum.id(), Optional.empty());
		}
		ByteBuf bytes = Unpooled.buffer();
		try {
			datum.stream.encode(new RegistryFriendlyByteBuf(bytes, registries), value);
			if (bytes.readableBytes() <= MOST) {
				return new DataPayload(body, datum.id(), Optional.of(ByteBufUtil.getBytes(bytes)));
			}
			LOG.error("Данные {} игрокам не показать: в них {} байт, а можно не больше {}", datum.id(), bytes.readableBytes(), MOST);
		} catch (RuntimeException | LinkageError fault) {
			LOG.error("Данные {} игрокам не показать", datum.id(), fault);
		} finally {
			bytes.release();
		}
		return null;
	}

	/** Весть с сервера. О данных мода, которого у игрока нет, знать ему незачем. */
	void heard(DataPayload news) {
		Datum<?> datum = Datum.of(news.data());
		if (datum != null && datum.stream != null) {
			heard(datum, news.value());
		}
	}

	private <T> void heard(Datum<T> datum, Optional<byte[]> value) {
		if (value.isEmpty()) {
			values.remove(datum);
			return;
		}
		try {
			values.put(datum, datum.stream.decode(new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(value.get()), registries)));
		} catch (RuntimeException | LinkageError fault) {
			LOG.error("Данные {} с сервера не прочесть", datum.id(), fault);
		}
	}
}
