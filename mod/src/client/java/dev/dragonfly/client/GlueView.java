package dev.dragonfly.client;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.client.render.GlueFilm;
import dev.dragonfly.Tuning;
import dev.dragonfly.construct.Glue;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.Selection;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.content.GlueItem;
import dev.dragonfly.content.LaunchBlock;
import dev.dragonfly.net.UngluePayload;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Клей глазами того, у кого он в руке: {@link GlueFilm плёнка} вокруг каждой склеенной области. Золотая — её соберёт стапель, серая —
 * стапеля рядом нет, ярче остальных — та, что под прицелом, а по той, что вот-вот появится, бегут штрихи.
 */
public final class GlueView {
	private static final GlueView INSTANCE = new GlueView();
	/** Раз во сколько тиков смотреть, не появился ли рядом стапель и не изменилась ли постройка. */
	private static final int LOOK = 10;
	/** Столько тиков блестит свежий клей. */
	private static final double FRESH = 12;
	private static final int PLAIN = 0xFFFFFF, WRONG = 0xFF6655;

	/** Что рассказал сервер: области и когда о каждой узнали. */
	private Map<Patch, Double> patches = Map.of();
	private @Nullable ClientLevel level;
	/** Те, что связаны со стапелем. */
	private final Set<Patch> held = new HashSet<>();
	private int age;

	// этот тик
	private boolean holding;
	private @Nullable Patch aimed, next;
	/** Можно ли такую склеить. */
	private boolean wrong;

	/** Кнопку ещё не отпустили: второй угол отметил бы сам себя. */
	private boolean pressed;
	private final Scout<Patch> scout = new Scout<>(Patch::around);

	// сколько соберёт стапель, на который смотрят
	private @Nullable BlockPos cradle;
	private Component gathers = Component.empty();
	private int wait;

	private GlueView() {
	}

	public static GlueView get() {
		return INSTANCE;
	}

	/** Сервер рассказал, что где склеено. */
	void show(ClientLevel here, List<Patch> all) {
		double now = ClientConstructs.of(here).now();
		Map<Patch, Double> known = level == here ? patches : Map.of();
		patches = new HashMap<>();
		all.forEach(patch -> patches.put(patch, known.getOrDefault(patch, now)));
		level = here;
		age = wait = 0;
	}

	void tick(Minecraft client) {
		pressed &= client.options.keyUse.isDown();
		aimed = next = null;
		LocalPlayer player = client.player;
		holding = player != null && player.isHolding(Contents.GLUE);
		if (!holding || !(player.level() instanceof ClientLevel here)) {
			scout.forget();
			return;
		}
		if (level != here) {
			patches = Map.of();
			held.clear();
			level = here;
		}
		if (--age <= 0) {
			age = LOOK;
			link(here);
		}
		ItemStack glue = player.getMainHandItem().is(Contents.GLUE) ? player.getMainHandItem() : player.getOffhandItem();
		BlockPos block = Preview.aimed(client);
		if (next(here, Corners.of(glue, here), block, player.isSecondaryUseActive())) {
			return;
		}
		aimed = target(here, player);
		BlockState state = block == null ? null : here.getBlockState(block);
		if (state != null && state.is(Contents.CRADLE) && !(Yard.contains(block) && state.getValue(LaunchBlock.AFLOAT))) {
			Caption.say(gathers(here, block));
		} else if (aimed != null) {
			Caption.say(sized("item.dragonfly.glue.here", aimed));
		}
	}

	private static Component sized(String text, Patch patch) {
		BlockPos size = patch.size();
		return Component.translatable(text, size.getX(), size.getY(), size.getZ());
	}

	/** Показывает, что склеит следующий щелчок. {@code false} — он только отметит первый угол. */
	private boolean next(ClientLevel here, @Nullable Corners corners, @Nullable BlockPos block, boolean whole) {
		if (corners != null) {
			scout.forget();
			next = Patch.of(corners.first(), Preview.second(corners, block));
			wrong = next.longest() > Patch.LONGEST;
			Caption.say(wrong ? Component.translatable("item.dragonfly.glue.too_long", Patch.LONGEST).withStyle(ChatFormatting.RED) : sized("item.dragonfly.glue.second", next));
			return true;
		}
		Scout.Found<Patch> found = whole && block != null ? scout.look(here, block, Tuning.MOST_BLOCKS.get()) : null;
		if (!whole) {
			scout.forget();
		}
		if (found != null) {
			next = found.more();
			wrong = found.tooMany() || next.longest() > Patch.LONGEST;
			Caption.say(!wrong ? sized("item.dragonfly.glue.whole", next)
					: Component.translatable(found.tooMany() ? "item.dragonfly.glue.endless" : "item.dragonfly.glue.too_long", found.tooMany() ? Tuning.MOST_BLOCKS.get() : Patch.LONGEST).withStyle(ChatFormatting.RED));
		}
		return found != null;
	}

	/** Находит стапели вплотную к областям и всё, что с ними связано. */
	private void link(ClientLevel here) {
		held.clear();
		Set<BlockPos> cradles = new HashSet<>();
		for (Patch patch : patches.keySet()) {
			Selection.find(here, new Patch(patch.low().offset(-1, -1, -1), patch.high().offset(1, 1, 1)), Contents.CRADLE, cradles::add);
		}
		for (BlockPos pos : cradles) {
			if (patches.keySet().stream().anyMatch(patch -> !held.contains(patch) && patch.joins(pos))) {
				held.addAll(Glue.around(patches.keySet(), pos));
			}
		}
	}

	/** Сколько блоков соберёт этот стапель — или почему не соберёт. */
	private Component gathers(ClientLevel here, BlockPos pos) {
		if (pos.equals(cradle) && --wait > 0) {
			return gathers;
		}
		long start = System.nanoTime();
		try {
			LongOpenHashSet blocks = Selection.glued(here, patches.keySet(), pos, Tuning.MOST_BLOCKS.get());
			Selection.leave(here, blocks);
			gathers = Component.translatable("block.dragonfly.cradle.gathers", blocks.size());
		} catch (AssemblyException refused) {
			gathers = refused.reason().copy().withStyle(ChatFormatting.RED);
		}
		cradle = pos;
		// огромную постройку пересчитывает реже: на это уходит не больше сотой доли времени
		wait = LOOK + (int) ((System.nanoTime() - start) / 500_000);
		return gathers;
	}

	/** Область под прицелом: самая маленькая вокруг блока, на который смотрят, а если там не склеено — первая на пути взгляда. */
	private @Nullable Patch target(ClientLevel here, LocalPlayer player) {
		Vec3 from = player.getEyePosition(), to = from.add(player.getViewVector(1).scale(GlueItem.FAR));
		BlockHitResult hit = here.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		boolean met = hit.getType() != HitResult.Type.MISS;
		double most = met ? hit.getLocation().distanceTo(from) / GlueItem.FAR : 1, nearest = Double.POSITIVE_INFINITY;
		Patch best = null;
		for (Patch patch : patches.keySet()) {
			ClientConstruct ship = ship(here, patch);
			if (ship == null && Yard.contains(patch.low())) {
				continue;
			}
			double[] within = Sight.within(patch.box(), ship == null ? from : ship.toYard(from), ship == null ? to : ship.toYard(to));
			// изнутри видно дальнюю стенку, а блок под прицелом важнее всего
			double at = met && patch.contains(hit.getBlockPos()) ? 0 : within == null ? Double.POSITIVE_INFINITY : within[0] > 0 ? within[0] : within[1];
			if (at <= most && (at < nearest || at == nearest && patch.volume() < best.volume())) {
				nearest = at;
				best = patch;
			}
		}
		return best;
	}

	private static @Nullable ClientConstruct ship(ClientLevel here, Patch patch) {
		return Yard.contains(patch.low()) ? ClientConstructs.of(here).at(patch.low().getX(), patch.low().getZ()) : null;
	}

	/** Конец основного прохода кадра. */
	void draw(Minecraft client, Vec3 camera) {
		if (!holding || client.options.hideGui || level == null || level != client.level) {
			return;
		}
		double now = ClientConstructs.of(level).now();
		List<GlueFilm.Coat> coats = new ArrayList<>();
		patches.forEach((patch, since) -> {
			double fresh = Math.max(0, 1 - (now - since) / FRESH);
			coat(coats, patch, PLAIN, (patch.equals(aimed) ? 1.5 : 1) * (1 + fresh * fresh), held.contains(patch), false);
		});
		if (next != null) {
			coat(coats, next, wrong ? WRONG : PLAIN, 1.4, true, true);
		}
		GlueFilm.draw(coats, camera);
	}

	private void coat(List<GlueFilm.Coat> coats, Patch patch, int color, double strength, boolean golden, boolean runs) {
		ClientConstruct ship = ship(level, patch);
		if (ship != null || !Yard.contains(patch.low())) {
			coats.add(new GlueFilm.Coat(patch, ship == null ? UnaryOperator.identity() : ship::toWorld, color, (float) strength, golden, runs));
		}
	}

	// руки

	/** Удар снимает клей, а не ломает блок: иначе с клеем в руке корабль легко испортить. */
	boolean hit(Minecraft client, LocalPlayer player, int clicks) {
		if (!player.getMainHandItem().is(Contents.GLUE) || player.isSpectator() || !player.mayBuild() || client.hitResult != null && client.hitResult.getType() == HitResult.Type.ENTITY) {
			return false;
		}
		if (clicks != 0) {
			player.swing(InteractionHand.MAIN_HAND);
			if (aimed != null) {
				ClientPlayNetworking.send(new UngluePayload(aimed));
			}
		}
		return true;
	}

	/** Зажатая кнопка щёлкает раз в четыре тика, а углу хватит и одного. */
	InteractionResult press(Player player, Level here, InteractionHand hand) {
		if (!here.isClientSide() || !player.getItemInHand(hand).is(Contents.GLUE)) {
			return InteractionResult.PASS;
		}
		boolean again = pressed;
		pressed = true;
		return again ? InteractionResult.FAIL : InteractionResult.PASS;
	}
}
