package dev.dragonfly.construct;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.engine.Report;
import dev.dragonfly.engine.protocol.Loose;
import dev.dragonfly.engine.protocol.Orders;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * Раскол. Самый большой кусок остаётся прежней конструкцией, а всё, что за него больше не держится, улетает отдельными — с той же
 * скоростью, со своими вещами и с теми, кто на нём стоял. Что именно отвалилось, говорит движок.
 *
 * <p>На новом месте двора кусок лежит в тех же клетках от нуля, что и на прежнем, поэтому и поза, и всё, что от неё отсчитано, остаются
 * верны.
 */
final class Parting {
	/** Столько новых конструкций и блоков в них — за тик. Остальные куски подождут следующего. */
	private static final int MOST = 8, BLOCKS = 40_000;
	/** Куски не больше этого ждать не станут, а рассыплются: иначе крушение оставило бы после себя сотни конструкций из одного блока. */
	private static final int CRUMB = 2;

	private record Fragment(ServerConstruct whole, LongOpenHashSet cells) {
	}

	/** @param torn часть его блоков пропала раньше, чем он отделился: он сам мог распасться */
	private record Piece(ServerConstruct whole, ServerConstruct construct, Cargo cargo, boolean torn) {
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final List<Fragment> loose = new ArrayList<>();

	Parting(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	Report.@Nullable Cells loose(Loose now) {
		ServerConstruct whole = constructs.get(now.body);
		if (whole == null) {
			return null;
		}
		LongOpenHashSet cells = new LongOpenHashSet(now.count);
		loose.add(new Fragment(whole, cells));
		return (x, y, z) -> cells.add(BlockPos.asLong(whole.zero.getX() + x, whole.zero.getY() + y, whole.zero.getZ() + z));
	}

	void act(Impacts impacts) {
		if (loose.isEmpty()) {
			return;
		}
		Set<ServerConstruct> later = new LinkedHashSet<>();
		List<Piece> pieces = new ArrayList<>();
		int blocks = 0;
		loose.sort(Comparator.comparingInt((Fragment one) -> one.cells.size()).reversed());
		for (Fragment one : loose) {
			// с прошлого шага блоки могли сменить
			boolean torn = one.cells.removeIf(cell -> level.getBlockState(BlockPos.of(cell)).isAir());
			if (one.cells.isEmpty()) {
				continue;
			}
			int plot = pieces.size() < MOST && blocks < BLOCKS ? constructs.freePlot() : -1;
			if (plot >= 0) {
				blocks += one.cells.size();
				pieces.add(cut(one, torn, plot));
			} else if (one.cells.size() <= CRUMB) {
				impacts.crumble(one.cells);
			} else {
				later.add(one.whole);
			}
		}
		loose.clear();
		fly(pieces);
		Orders orders = constructs.orders();
		later.forEach(whole -> orders.doubt(whole.id));
	}

	/** Отделяет кусок по просьбе игрока или мода. */
	ServerConstruct split(ServerConstruct whole, LongOpenHashSet cells, @Nullable ServerPlayer who) throws AssemblyException {
		LongOpenHashSet rest = whole.cells();
		cells.retainAll(rest);
		Selection.leave(level, cells);
		if (cells.isEmpty()) {
			throw Assembly.refusal("nothing");
		}
		if (cells.size() == rest.size()) {
			throw Assembly.refusal("whole");
		}
		Assembly.Petition petition = Assembly.ask(level, who, whole, cells);
		int plot = constructs.freePlot();
		if (plot < 0) {
			throw Assembly.refusal("no_room");
		}
		// выбранное не обязано быть связным: что само по себе, то и отделится само
		Piece piece = cut(new Fragment(whole, cells), true, plot);
		petition.sign(piece.construct);
		fly(List.of(piece));
		return piece.construct;
	}

	/** Снимает кусок с прежнего места и заводит для него новое. */
	private Piece cut(Fragment one, boolean torn, int plot) {
		ServerConstruct whole = one.whole;
		Cargo cargo = new Cargo(level, one.cells);
		ServerConstruct piece = constructs.create(plot, whole.frame(), cargo.columns(whole.zero));
		piece.inherit(whole);
		piece.live(whole.live());
		piece.from = whole.id;
		piece.wave = whole.wave;
		piece.waved = whole.waved;
		piece.stays = whole.stays;
		return new Piece(whole, piece, cargo, torn);
	}

	private void fly(List<Piece> pieces) {
		// чанки всех мест загружаются разом, поэтому сначала заводят все
		for (Piece piece : pieces) {
			piece.cargo.settle(constructs, piece.construct, piece.whole.zero);
			piece.cargo.announce();
			constructs.tell(piece.construct);
			// каждый блок куска летит дальше, как летел
			constructs.orders().inherit(piece.construct.id, piece.whole.id);
			if (piece.torn) {
				constructs.orders().doubt(piece.construct.id);
			}
		}
		for (Piece piece : pieces) {
			constructs.tell(piece.whole);
			constructs.walking().part(piece.whole, piece.construct);
			constructs.grips().part(piece.whole, piece.construct);
		}
		// моды — когда разошлись все: в ответ они могут сделать что угодно
		for (Piece piece : pieces) {
			if (piece.whole.exists() && piece.construct.exists()) {
				ConstructEvents.PARTED.invoker().parted(piece.whole, piece.construct);
			}
			constructs.appeared(piece.construct, ConstructEvents.Origin.PARTED);
		}
	}
}
