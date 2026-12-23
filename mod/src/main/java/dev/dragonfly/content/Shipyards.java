package dev.dragonfly.content;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/** Что игрок делает с постройками — киянкой, килем или командой — и что ему при этом говорят. */
public final class Shipyards {
	private Shipyards() {
	}

	/** Спускает всё, что связано с этим блоком. */
	public static ServerConstruct launch(ServerLevel level, BlockPos pos, @Nullable ServerPlayer who) throws AssemblyException {
		return launched(Assembly.launch(level, pos), who);
	}

	/** Берёт ровно то, что в коробке: в мире — спускает, на конструкции — отделяет. */
	public static ServerConstruct box(ServerLevel level, BlockPos first, BlockPos second, @Nullable ServerPlayer who) throws AssemblyException {
		LongOpenHashSet blocks = Assembly.box(level, first, second);
		ServerConstruct whole = ServerConstructs.at(level, first);
		return launched(whole == null ? Assembly.assemble(level, blocks) : ServerConstructs.of(level).split(whole, blocks), who);
	}

	private static ServerConstruct launched(ServerConstruct construct, @Nullable ServerPlayer who) {
		say(who, Component.translatable("construct.dragonfly.launched", construct.cells().size()));
		return construct;
	}

	/** Сажает, а если она уже садится — отпускает. */
	public static void land(ServerConstruct construct, @Nullable ServerPlayer who) throws AssemblyException {
		ServerConstructs constructs = ServerConstructs.of(construct.level());
		if (constructs.landing(construct)) {
			constructs.letGo(construct);
			say(who, Component.translatable("construct.dragonfly.let_go"));
		} else {
			constructs.land(construct, who);
			say(who, Component.translatable("construct.dragonfly.landing"));
		}
	}

	static void say(@Nullable ServerPlayer who, Component message) {
		if (who != null) {
			who.displayClientMessage(message, true);
		}
	}
}
