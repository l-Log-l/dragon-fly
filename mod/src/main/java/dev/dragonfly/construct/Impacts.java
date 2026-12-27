package dev.dragonfly.construct;

import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.engine.protocol.Cracked;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Smashed;
import dev.dragonfly.engine.protocol.Struck;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.net.RubblePayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Что удары конструкций делают с миром: гремят, ломают блоки, оставляют трещины. Что сломалось, уже решил движок; здесь это случается в игре. */
final class Impacts {
	/** Осколки — не больше чем у стольких блоков за тик: при крушении их ломаются тысячи. И дальше стольких блоков их не видно. */
	private static final int SHOWN = 32, SEEN = 128;
	/** Столько тиков движок помнит трещину, и столько же её показывает игра. */
	private static final int HEAL = 400;
	/** Слышно не больше стольких ударов за тик, а одну и ту же пару — не чаще раза в столько тиков. */
	private static final int HEARD = 8, PAUSE = 4;
	private record Broken(long of, BlockPos block, long by, float speed) {
	}

	private record Damaged(long of, BlockPos block, float part) {
	}

	/** Удар двух тел за тик. {@code normal} — от второго к первому. */
	private record Blow(long a, long b, BlockPos blockA, BlockPos blockB, Vec3 point, Vec3 normal, double energy, double mass) {
	}

	private record Pair(long a, long b) {
	}

	private static final class Crack {
		final int id;
		long until;

		Crack(int id) {
			this.id = id;
		}
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final Spoils spoils;
	private final Charges charges;
	private final List<Broken> broken = new ArrayList<>();
	private final List<Damaged> damaged = new ArrayList<>();
	/** Что за этот тик разлетелось на осколки. */
	private final List<RubblePayload.Piece> rubble = new ArrayList<>();
	private final Map<Pair, Blow> blows = new HashMap<>();
	/** Когда пара тел ударялась в последний раз и с какой силой. */
	private final Map<Pair, Blow> heard = new HashMap<>();
	private long quietUntil;
	private final Long2ObjectOpenHashMap<Crack> cracks = new Long2ObjectOpenHashMap<>();
	/** Номера трещин отрицательные: положительные игра раздаёт тем, кто копает. */
	private int lastCrack = Integer.MIN_VALUE;

	Impacts(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
		spoils = new Spoils(level, constructs);
		charges = new Charges(level);
	}

	// что сказал движок

	void struck(Struck now) {
		if (now.energy >= Tremor.QUIET) {
			// масса, у которой с такой скоростью как раз столько энергии: столько и остановилось
			blows.put(new Pair(Math.min(now.a, now.b), Math.max(now.a, now.b)), new Blow(now.a, now.b, new BlockPos(now.blockAX, now.blockAY, now.blockAZ),
					new BlockPos(now.blockBX, now.blockBY, now.blockBZ), new Vec3(Pose.blocks(now.pointX), Pose.blocks(now.pointY), Pose.blocks(now.pointZ)),
					new Vec3(now.normalX, now.normalY, now.normalZ), now.energy, 2 * now.energy / (now.speed * now.speed)));
		}
	}

	void smashed(Smashed now) {
		broken.add(new Broken(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.by, now.speed));
	}

	void cracked(Cracked now) {
		damaged.add(new Damaged(now.body, new BlockPos(now.blockX, now.blockY, now.blockZ), now.part));
	}

	// что случилось в игре

	void act() {
		if (!blows.isEmpty()) {
			sound();
		}
		broken.forEach(this::smash);
		broken.clear();
		charges.tick();
		for (Damaged one : damaged) {
			crack(one);
		}
		damaged.clear();
		if (level.getGameTime() % HEAL == 0) {
			cracks.values().removeIf(crack -> crack.until < level.getGameTime());
		}
	}

	/** Всё, что могло сломаться в этом тике, сломалось: пора выпасть вещам и разлететься осколкам. */
	void settle() {
		spoils.settle();
		if (!rubble.isEmpty()) {
			scatter();
			rubble.clear();
		}
	}

	/** Сервер останавливается: вещи, которые ещё ждали других таких же, выпадают сейчас. */
	void spill() {
		spoils.spill();
	}

	/** Где этот блок в игре: у рельефа — в мире, у конструкции — во дворе. {@code null} — его уже негде искать. */
	private @Nullable BlockPos place(long body, BlockPos block) {
		ServerConstruct construct = body == 0 ? null : constructs.get(body);
		BlockPos pos = body == 0 ? block : construct == null ? null : construct.zero.offset(block);
		return pos != null && level.isLoaded(pos) ? pos : null;
	}

	private void smash(Broken one) {
		BlockPos pos = place(one.of, one.block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		if (state == null || state.isAir()) {
			return;
		}
		ServerConstruct of = constructs.get(one.of), by = constructs.get(one.by);
		ConstructEvents.SMASH.invoker().smash(level, pos, state, of, by, one.speed);
		if (charges.takes(state)) {
			ServerPlayer blamed = by == null ? null : constructs.grips().blamed(by);
			charges.burst(pos, of, blamed != null || of == null ? blamed : constructs.grips().blamed(of));
			return;
		}
		rubble.add(new RubblePayload.Piece(pos, state, (int) one.speed));
		remove(pos, state, true);
	}

	/** Ломает блок так, как это сделал бы взрыв: вещи из него и в нём выпадают. Чужой динамит от удара загорается. */
	private void remove(BlockPos pos, BlockState state, boolean struck) {
		if (!struck || !(state.getBlock() instanceof TntBlock) || !TntBlock.prime(level, pos)) {
			spoils.take(pos, state);
			state.spawnAfterBreak(level, pos, ItemStack.EMPTY, false);
		}
		level.setBlock(pos, level.getFluidState(pos).createLegacyBlock(), Block.UPDATE_ALL);
		level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(state));
	}

	/** Обломок мельче, чем стоит считать отдельно: он рассыпается на вещи. */
	void crumble(LongSet cells) {
		cells.forEach(cell -> {
			BlockPos pos = BlockPos.of(cell);
			BlockState state = level.getBlockState(pos);
			if (!state.isAir()) {
				rubble.add(new RubblePayload.Piece(pos, state, 0));
				remove(pos, state, false);
			}
		});
	}

	/** Рассказывает об осколках тем, кому их видно. */
	private void scatter() {
		int each = Mth.positiveCeilDiv(rubble.size(), SHOWN);
		List<RubblePayload.Piece> shown = IntStream.range(0, rubble.size()).filter(i -> i % each == 0).mapToObj(rubble::get).toList();
		List<Vec3> places = shown.stream().map(piece -> Constructs.toWorld(level, Vec3.atCenterOf(piece.pos()))).toList();
		for (ServerPlayer player : level.players()) {
			List<RubblePayload.Piece> near = IntStream.range(0, shown.size()).filter(i -> player.getEyePosition().closerThan(places.get(i), SEEN)).mapToObj(shown::get).toList();
			if (!near.isEmpty() && ServerPlayNetworking.canSend(player, RubblePayload.TYPE)) {
				ServerPlayNetworking.send(player, new RubblePayload(constructs.step(), near, each));
			}
		}
	}

	// трещины

	private void crack(Damaged one) {
		BlockPos pos = place(one.of, one.block);
		if (pos != null && !level.getBlockState(pos).isAir()) {
			Crack crack = cracks.computeIfAbsent(pos.asLong(), key -> new Crack(lastCrack++));
			crack.until = level.getGameTime() + HEAL;
			level.destroyBlockProgress(crack.id, pos, Mth.clamp((int) (one.part * 10), 0, 9));
		}
	}

	/** Блок сменился: трещины были на прежнем. */
	void changed(BlockPos pos) {
		Crack crack = cracks.isEmpty() ? null : cracks.remove(pos.asLong());
		if (crack != null) {
			level.destroyBlockProgress(crack.id, pos, -1);
		}
	}

	// звук

	private void sound() {
		long now = level.getGameTime();
		if (now >= quietUntil) {
			heard.clear();
			quietUntil = now + PAUSE;
		}
		List<Blow> loudest = new ArrayList<>(blows.values());
		blows.clear();
		loudest.sort(Comparator.comparingDouble(Blow::energy).reversed());
		int left = HEARD;
		for (Blow blow : loudest) {
			Pair pair = new Pair(Math.min(blow.a, blow.b), Math.max(blow.a, blow.b));
			Blow last = heard.get(pair);
			// лёгкое дребезжит, и каждый его стук отдельно не слышен
			if (blow.energy < Tremor.LEAST && last != null && blow.energy < last.energy * 4) {
				continue;
			}
			if (left-- == 0) {
				break;
			}
			heard.put(pair, blow);
			quake(blow);
			BlockState a = state(blow.a, blow.blockA), loud = a == null ? state(blow.b, blow.blockB) : a;
			if (loud != null) {
				level.gameEvent(GameEvent.HIT_GROUND, blow.point, GameEvent.Context.of(loud));
			}
		}
	}

	/** Рассказывает об ударе всем, кому его слышно. */
	private void quake(Blow told) {
		Blow blow = fallen(told);
		Tremor tremor = new Tremor(blow.energy, blow.mass);
		double reach = tremor.reach();
		BlockState air = Blocks.AIR.defaultBlockState();
		QuakePayload message = new QuakePayload(constructs.step(), middle(blow, tremor.size()), blow.normal.toVector3f(), (float) blow.energy, (float) blow.mass,
				Objects.requireNonNullElse(state(blow.b, blow.blockB), air), Objects.requireNonNullElse(state(blow.a, blow.blockA), air), Math.max(blow.a, 0));
		for (ServerPlayer player : level.players()) {
			if (player.getEyePosition().closerThan(blow.point, reach) && ServerPlayNetworking.canSend(player, QuakePayload.TYPE)) {
				ServerPlayNetworking.send(player, message);
			}
		}
	}

	/** Из двух конструкций падает та, что легче, а порядок у движка свой: без этого ядро, пробившее палубу, пылило бы вниз. */
	private Blow fallen(Blow blow) {
		ServerConstruct a = constructs.get(blow.a), b = constructs.get(blow.b);
		boolean other = a != null && b != null && !b.pinned() && (a.pinned() || b.mass() < a.mass());
		return other ? new Blow(blow.b, blow.a, blow.blockB, blow.blockA, blow.point, blow.normal.reverse(), blow.energy, blow.mass) : blow;
	}

	/**
	 * Ударяется обычно угол, а грохочет и пылит всё, что упало: место удара сдвигают под его середину, но не дальше того, что остановилось. Если
	 * упавшее накренилось, прижато не всё его дно, и середина прижатого — там, где до земли остался блок.
	 */
	private Vec3 middle(Blow blow, double size) {
		ServerConstruct one = constructs.get(blow.a);
		if (one == null) {
			return blow.point;
		}
		Vec3 center = one.center(), aside = one.frame().out(center.x, center.y, center.z).subtract(blow.point);
		aside = aside.subtract(blow.normal.scale(aside.dot(blow.normal)));
		Vec3 up = one.frame().turnIn(blow.normal);
		double flat = Math.min(Math.max(Math.abs(up.x), Math.max(Math.abs(up.y), Math.abs(up.z))), 1), lean = Math.sqrt(1 - flat * flat) / flat;
		return blow.point.add(aside.scale(Math.min(1, Math.min(1.5 * size, 1 / Math.max(lean, 1e-6)) / Math.max(aside.length(), 1e-6))));
	}

	private @Nullable BlockState state(long body, BlockPos block) {
		BlockPos pos = place(body, block);
		BlockState state = pos == null ? null : level.getBlockState(pos);
		return state == null || state.isAir() ? null : state;
	}
}
