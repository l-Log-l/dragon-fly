package dev.dragonfly.net;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Rooms;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import it.unimi.dsi.fastutil.longs.LongIterable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Корпус конструкции изнутри: какие её клетки закрыты от воды и к какому отсеку относятся.
 *
 * @param whole игрок ещё ничего о нём не знает; иначе здесь только те секции, что сменились
 * @param last  это последняя часть: большой корпус в один пакет не помещается
 * @param fills что сейчас налито — в последней части
 */
public record RoomsPayload(long id, boolean whole, boolean last, List<Section> sections, List<Rooms.Fill> fills) implements CustomPacketPayload {
	/** Столько отрезков — в одном пакете: это не больше четверти того, что пропускает игра. */
	private static final int MOST = 50_000;

	/**
	 * Секция корпуса: одинаковые клетки подряд идут одним отрезком.
	 *
	 * @param at    её номер от нуля конструкции
	 * @param cells {@link Rooms#cells}; одни нули — такой секции больше нет
	 */
	public record Section(long at, char[] cells) {
		private static final char[] NOTHING = new char[Rooms.CELLS];
		static final StreamCodec<ByteBuf, Section> CODEC = StreamCodec.of(Section::write, Section::read);

		public boolean empty() {
			return Arrays.equals(cells, NOTHING);
		}

		private int runs() {
			int runs = 1;
			for (int i = 1; i < Rooms.CELLS; i++) {
				runs += cells[i] == cells[i - 1] ? 0 : 1;
			}
			return runs;
		}

		private static void write(ByteBuf b, Section section) {
			b.writeLong(section.at);
			for (int from = 0, to; from < Rooms.CELLS; from = to) {
				char what = section.cells[from];
				for (to = from + 1; to < Rooms.CELLS && section.cells[to] == what; ) {
					to++;
				}
				VarInt.write(b, what);
				VarInt.write(b, to - from);
			}
		}

		private static Section read(ByteBuf b) {
			long at = b.readLong();
			char[] cells = new char[Rooms.CELLS];
			for (int from = 0; from < Rooms.CELLS; ) {
				int what = VarInt.read(b), length = VarInt.read(b);
				if (what < 0 || what > Character.MAX_VALUE || length <= 0 || length > Rooms.CELLS - from) {
					throw new DecoderException("корпус записан неверно");
				}
				Arrays.fill(cells, from, from + length, (char) what);
				from += length;
			}
			return new Section(at, cells);
		}
	}

	static final StreamCodec<ByteBuf, Rooms.Fill> FILL = StreamCodec.composite(ByteBufCodecs.VAR_INT, Rooms.Fill::room, ByteBufCodecs.idMapper(BuiltInRegistries.FLUID),
			Rooms.Fill::fluid, ByteBufCodecs.FLOAT, Rooms.Fill::water, ByteBufCodecs.FLOAT, Rooms.Fill::level, Rooms.Fill::new);

	public static final Type<RoomsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "rooms"));
	public static final StreamCodec<ByteBuf, RoomsPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, RoomsPayload::id, ByteBufCodecs.BOOL, RoomsPayload::whole,
			ByteBufCodecs.BOOL, RoomsPayload::last, Section.CODEC.apply(ByteBufCodecs.list()), RoomsPayload::sections, FILL.apply(ByteBufCodecs.list()), RoomsPayload::fills,
			RoomsPayload::new);

	/** Корпус этой конструкции: секции с этими номерами. */
	public static List<RoomsPayload> of(Construct construct, LongIterable sections, boolean whole) {
		Rooms rooms = construct.rooms();
		List<RoomsPayload> all = new ArrayList<>();
		List<Section> some = new ArrayList<>();
		int size = 0;
		for (long at : sections) {
			Section section = new Section(at, rooms.cells().getOrDefault(at, Section.NOTHING));
			int runs = section.runs();
			if (size + runs > MOST && size > 0) {
				all.add(new RoomsPayload(construct.id, whole && all.isEmpty(), false, some, List.of()));
				some = new ArrayList<>();
				size = 0;
			}
			some.add(section);
			size += runs;
		}
		all.add(new RoomsPayload(construct.id, whole && all.isEmpty(), true, some, rooms.fills()));
		return all;
	}

	@Override
	public Type<RoomsPayload> type() {
		return TYPE;
	}
}
