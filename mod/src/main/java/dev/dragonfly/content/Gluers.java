package dev.dragonfly.content;

import dev.dragonfly.construct.Glue;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.net.GluePayload;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Те, у кого в руке клей: только им видны склеенные области и только им о них рассказывают. */
public final class Gluers {
	/** Дальше этого области не видны, блоков, и больше стольких разом — тоже: ближние важнее. */
	private static final double FAR = 96;
	private static final int MOST = 512;
	/** Раз во сколько тиков смотреть, не подошёл ли игрок к другим областям. */
	private static final int LOOK = 10;

	/** Что игроку уже рассказали. */
	private record Seen(Glue glue, int version, List<Patch> patches) {
	}

	private static final Map<ServerPlayer, Seen> SEEN = new WeakHashMap<>();

	private Gluers() {
	}

	/** Конец тика: рассказывает, что переменилось. */
	public static void tick(ServerLevel level) {
		for (ServerPlayer player : level.players()) {
			if (!player.isHolding(Contents.GLUE) || !ServerPlayNetworking.canSend(player, GluePayload.TYPE)) {
				SEEN.remove(player);
				continue;
			}
			Glue glue = ServerConstructs.of(level).glue();
			Seen seen = SEEN.get(player);
			boolean same = seen != null && seen.glue == glue;
			if (same && seen.version == glue.version() && (level.getGameTime() + player.getId()) % LOOK != 0) {
				continue;
			}
			List<Patch> patches = near(level, glue, player.getEyePosition(), player);
			if (!same || !seen.patches.equals(patches)) {
				ServerPlayNetworking.send(player, new GluePayload(patches));
			}
			SEEN.put(player, new Seen(glue, glue.version(), patches));
		}
	}

	public static void forget(ServerPlayer player) {
		SEEN.remove(player);
	}

	private static List<Patch> near(ServerLevel level, Glue glue, Vec3 eyes, ServerPlayer player) {
		ServerConstructs constructs = ServerConstructs.of(level);
		List<Patch> near = glue.all().stream().filter(patch -> distance(level, eyes, patch) <= FAR && constructs.shows(player, patch.low())).toList();
		return near.size() <= MOST ? near : near.stream().sorted(Comparator.comparingDouble(patch -> distance(level, eyes, patch))).limit(MOST).toList();
	}

	/** Как далеко до области от этого места мира, блоков: она может быть и на корабле. */
	static double distance(ServerLevel level, Vec3 from, Patch patch) {
		ServerConstruct ship = ServerConstructs.at(level, patch.low());
		return Math.sqrt(patch.box().distanceToSqr(ship == null ? from : ship.toYard(from)));
	}
}
