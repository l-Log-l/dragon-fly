package dev.dragonfly.client;

import dev.dragonfly.client.mixin.GuiAccessor;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.construct.Selection;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;

/** Что сделает киянка в руке игрока: контур того, что поедет, место, куда встанет конструкция, или отмеченная коробка. */
public final class Preview {
	private static final Preview INSTANCE = new Preview();
	private static final int GOES = 0xFFFFFF, TOO_MANY = 0xFF5555, BOX = 0x55FFFF;
	private static final int BRIGHT = 0xFF000000, FAINT = 0x40000000;
	private static final float WIDTH = 2.5f;
	/** Столько блоков осматривать за тик: четверть миллисекунды на тысячу. */
	private static final int PACE = 4096;
	/** Столько тиков верить найденному: постройку могли изменить. */
	private static final int REFRESH = 10;
	/** Больше линий не рисовать: вместо них — коробка. */
	private static final int MOST_LINES = 6000;
	/** Столько тиков подпись гаснет, если её не подновлять. */
	private static final int CAPTION = 20;

	/** Найденная постройка. */
	private record Found(LongOpenHashSet blocks, boolean tooMany, List<Outline.Line> lines) {
		private static Found of(Selection selection) {
			LongOpenHashSet blocks = selection.blocks();
			List<Outline.Line> lines = Outline.of(blocks);
			return new Found(blocks, selection.tooMany(), lines.size() <= MOST_LINES ? lines : Outline.of(around(blocks)));
		}

		private static AABB around(LongOpenHashSet blocks) {
			AABB box = new AABB(BlockPos.of(blocks.iterator().nextLong()));
			for (long block : blocks) {
				box = box.minmax(new AABB(BlockPos.of(block)));
			}
			return box;
		}
	}

	/** Сколько блоков самое большее спустит киянка: правило мира. */
	private int most;
	private @Nullable Selection growing;
	private @Nullable CompletableFuture<Found> counting;
	private @Nullable Found found;
	private int age;
	private @Nullable Component caption;
	/** Коробка на движущейся конструкции: рисуется каждый кадр. */
	private @Nullable AABB aboard;
	private @Nullable ClientConstruct whose;

	private Preview() {
	}

	public static Preview get() {
		return INSTANCE;
	}

	void most(int blocks) {
		most = blocks;
		forget();
	}

	private void forget() {
		growing = null;
		counting = null;
		found = null;
	}

	/** Новый тик. Нарисованное здесь видно до следующего. */
	void tick(Minecraft client) {
		aboard = null;
		LocalPlayer player = client.player;
		if (player == null || !player.isHolding(Contents.MALLET)) {
			forget();
			return;
		}
		ClientLevel level = player.level() instanceof ClientLevel here ? here : null;
		BlockPos aimed = client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
		ItemStack mallet = player.getMainHandItem().is(Contents.MALLET) ? player.getMainHandItem() : player.getOffhandItem();
		Corners corners = Corners.of(mallet, level);
		if (corners != null) {
			forget();
			box(level, corners, aimed);
		} else if (aimed == null) {
			forget();
		} else if (Yard.contains(aimed)) {
			forget();
			landing(ClientConstructs.of(level).at(aimed.getX(), aimed.getZ()));
		} else {
			building(level, aimed);
		}
	}

	private void box(ClientLevel level, Corners corners, @Nullable BlockPos aimed) {
		BlockPos first = corners.first();
		BlockPos second = corners.second().orElse(aimed != null && Yard.plot(aimed.getX(), aimed.getZ()) == Yard.plot(first.getX(), first.getZ()) ? aimed : first);
		AABB box = AABB.encapsulatingFullBlocks(first, second);
		say(Component.translatable("item.dragonfly.mallet.box", (int) box.getXsize(), (int) box.getYsize(), (int) box.getZsize()));
		if (Yard.contains(first)) {
			aboard = box;
			whose = ClientConstructs.of(level).at(first.getX(), first.getZ());
		} else {
			draw(Outline.of(box), BOX);
		}
	}

	private void landing(@Nullable ClientConstruct construct) {
		Placement place = construct == null ? null : Placement.nearest(construct.zero, construct.frame(), construct.box());
		if (place != null) {
			draw(Outline.of(place.frame().out(construct.box())), BOX);
		}
	}

	private void building(ClientLevel level, BlockPos aimed) {
		if (found != null && !found.blocks.contains(aimed.asLong())) {
			forget();
		}
		if (counting != null && counting.isDone()) {
			found = counting.join();
			counting = null;
			age = 0;
		}
		if (growing == null && counting == null && (found == null || ++age > REFRESH)) {
			growing = new Selection(level, aimed, most);
		}
		if (growing != null) {
			growing.grow(PACE);
			if (growing.done()) {
				Selection whole = growing;
				growing = null;
				if (whole.blocks().isEmpty()) {
					found = null;
				} else {
					counting = CompletableFuture.supplyAsync(() -> Found.of(whole), Util.backgroundExecutor());
				}
			}
		}
		if (found != null) {
			draw(found.lines, found.tooMany ? TOO_MANY : GOES);
			say(found.tooMany ? Component.translatable("construct.dragonfly.refusal.too_many", most).withStyle(ChatFormatting.RED)
					: Component.translatable("item.dragonfly.mallet.goes", found.blocks.size()));
		}
	}

	/** Новый кадр: коробка едет вместе с конструкцией. */
	public void frame() {
		if (aboard != null && whose != null) {
			draw(Outline.of(aboard).stream().map(line -> new Outline.Line(whose.toWorld(line.from()), whose.toWorld(line.to()))).toList(), BOX);
		}
	}

	/** То, что загорожено, видно бледно: так заметно, если с постройкой связано что-то под землёй. */
	private static void draw(List<Outline.Line> lines, int color) {
		for (Outline.Line line : lines) {
			Gizmos.line(line.from(), line.to(), color | BRIGHT, WIDTH);
			Gizmos.line(line.from(), line.to(), color | FAINT, WIDTH).setAlwaysOnTop();
		}
	}

	/** Подпись над панелью. Что уже сказали там другие, она не перебивает. */
	private void say(Component text) {
		GuiAccessor gui = (GuiAccessor) Minecraft.getInstance().gui;
		if (gui.dragonfly$messageTime() > 0 && gui.dragonfly$message() != caption) {
			return;
		}
		caption = text;
		Minecraft.getInstance().gui.setOverlayMessage(text, false);
		gui.dragonfly$messageTime(CAPTION);
	}
}
