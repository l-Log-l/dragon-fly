package dev.dragonfly.content;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Glue;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.Selection;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Wave;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Что игрок делает с постройками — киянкой, килем или стапелем: что ему при этом говорят и как по ним идёт {@link Wave волна}. */
public final class Shipyards {
	private Shipyards() {
	}

	/** Спускает всё, что связано с этим блоком. */
	static void launch(ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException {
		Assembly.allow(who);
		launched(Assembly.launch(level, pos, who), null, pos, false, who);
	}

	/** Берёт ровно то, что в коробке: в мире — спускает, на конструкции — отделяет. */
	static void box(ServerLevel level, BlockPos first, BlockPos second, @Nullable ServerPlayer who) throws AssemblyException {
		take(level, Assembly.box(level, first, second), first, false, who);
	}

	/**
	 * Берёт ровно то, что склеено с этим блоком: в мире — спускает, на конструкции — отделяет.
	 *
	 * @return клетка двора, где этот блок теперь
	 */
	static BlockPos glued(ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException {
		return take(level, Selection.glued(level, ServerConstructs.of(level).glue().all(), pos, Tuning.MOST_BLOCKS.get()), pos, true, who);
	}

	/** Склеена ли с этим блоком конструкции лишь её часть: шлюпка на палубе. */
	static boolean holdsPart(ServerConstruct ship, BlockPos pos) throws AssemblyException {
		ServerLevel level = ship.level();
		List<Patch> glue = ServerConstructs.of(level).glue().all();
		if (Glue.around(glue, pos).isEmpty()) {
			return false;
		}
		LongOpenHashSet blocks = Selection.glued(level, glue, pos, Integer.MAX_VALUE);
		// вода в бассейне ни к чему не клеится и сама по себе кораблём не останется
		return ship.cells().longStream().anyMatch(cell -> !blocks.contains(cell) && Selection.movable(level, BlockPos.of(cell)));
	}

	private static BlockPos take(ServerLevel level, LongOpenHashSet blocks, BlockPos heart, boolean glued, @Nullable ServerPlayer who) throws AssemblyException {
		Assembly.allow(who);
		ServerConstruct whole = ServerConstructs.at(level, heart);
		return launched(whole == null ? Assembly.assemble(level, blocks, who) : ServerConstructs.of(level).split(whole, blocks, who), whole, heart, glued, who);
	}

	/**
	 * @param whole от чего она отделилась; {@code null} — собрана из блоков мира
	 * @param heart откуда разойдётся волна: клетка на прежнем месте
	 * @return та же клетка на новом
	 */
	private static BlockPos launched(ServerConstruct construct, @Nullable ServerConstruct whole, BlockPos heart, boolean glued, @Nullable ServerPlayer who) {
		BlockPos now = whole == null ? BlockPos.containing(construct.toYard(Vec3.atCenterOf(heart))) : construct.zero.offset(heart.subtract(whole.zero));
		// то, что отделилось на ходу, ждать волну не может
		ServerConstructs.of(construct.level()).wave(construct, Wave.over(construct, now, false, glued), whole == null);
		say(who, Component.translatable("construct.dragonfly.launched", construct.cells().size()));
		return now;
	}

	/**
	 * Сажает, а если она уже садится — отпускает.
	 *
	 * @param heart блок, которым её сажают: в нём и сойдётся волна
	 */
	static void land(ServerConstruct construct, BlockPos heart, boolean glued, @Nullable ServerPlayer who) throws AssemblyException {
		Assembly.allow(who);
		ServerConstructs constructs = ServerConstructs.of(construct.level());
		if (constructs.landing(construct)) {
			constructs.letGo(construct);
			say(who, Component.translatable("construct.dragonfly.let_go"));
		} else {
			constructs.land(construct, who, heart, glued);
			constructs.calm(construct);
			say(who, Component.translatable("construct.dragonfly.landing"));
		}
	}

	static void say(@Nullable ServerPlayer who, Component message) {
		if (who != null) {
			who.displayClientMessage(message, true);
		}
	}
}
