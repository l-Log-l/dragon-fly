package dev.dragonfly.client;

import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.Corners;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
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
	/** Больше линий не рисовать: вместо них — коробка. */
	private static final int MOST_LINES = 6000;

	/** Сколько блоков самое большее можно спустить разом: правило мира. */
	private int most;
	private final Scout<List<Outline.Line>> scout = new Scout<>(Preview::outline);
	/** Коробка на движущейся конструкции: рисуется каждый кадр. */
	private @Nullable AABB aboard;
	private @Nullable ClientConstruct whose;

	private Preview() {
	}

	public static Preview get() {
		return INSTANCE;
	}

	private static List<Outline.Line> outline(LongOpenHashSet blocks) {
		List<Outline.Line> lines = Outline.of(blocks);
		return lines.size() <= MOST_LINES ? lines : Outline.of(Patch.around(blocks).box());
	}

	int most() {
		return most;
	}

	void most(int blocks) {
		most = blocks;
		scout.forget();
	}

	/** Новый тик. Нарисованное здесь видно до следующего. */
	void tick(Minecraft client) {
		aboard = null;
		LocalPlayer player = client.player;
		if (player == null || !player.isHolding(Contents.MALLET)) {
			scout.forget();
			return;
		}
		ClientLevel level = player.level() instanceof ClientLevel here ? here : null;
		BlockPos aimed = aimed(client);
		ItemStack mallet = player.getMainHandItem().is(Contents.MALLET) ? player.getMainHandItem() : player.getOffhandItem();
		Corners corners = Corners.of(mallet, level);
		if (corners != null) {
			scout.forget();
			box(level, corners, aimed);
		} else if (aimed == null) {
			scout.forget();
		} else if (Yard.contains(aimed)) {
			scout.forget();
			landing(ClientConstructs.of(level).at(aimed.getX(), aimed.getZ()));
		} else {
			building(level, aimed);
		}
	}

	/** Блок под прицелом. */
	static @Nullable BlockPos aimed(Minecraft client) {
		return client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
	}

	/** Второй угол коробки: отмеченный, а пока его нет — под прицелом. */
	static BlockPos second(Corners corners, @Nullable BlockPos aimed) {
		BlockPos first = corners.first();
		return corners.second().orElse(aimed != null && Yard.plot(aimed.getX(), aimed.getZ()) == Yard.plot(first.getX(), first.getZ()) ? aimed : first);
	}

	private void box(ClientLevel level, Corners corners, @Nullable BlockPos aimed) {
		BlockPos first = corners.first();
		AABB box = AABB.encapsulatingFullBlocks(first, second(corners, aimed));
		Caption.say(Component.translatable("item.dragonfly.mallet.box", (int) box.getXsize(), (int) box.getYsize(), (int) box.getZsize()));
		if (Yard.contains(first)) {
			aboard = box;
			whose = ClientConstructs.of(level).at(first.getX(), first.getZ());
		} else {
			draw(Outline.of(box), BOX);
		}
	}

	private void landing(@Nullable ClientConstruct construct) {
		if (construct != null) {
			draw(Outline.of(Placement.nearest(construct.zero, construct.frame(), construct.box()).frame().out(construct.box())), BOX);
		}
	}

	private void building(ClientLevel level, BlockPos aimed) {
		Scout.Found<List<Outline.Line>> found = scout.look(level, aimed, most);
		if (found != null) {
			draw(found.more(), found.tooMany() ? TOO_MANY : GOES);
			Caption.say(found.tooMany() ? Component.translatable("construct.dragonfly.refusal.too_many", most).withStyle(ChatFormatting.RED)
					: Component.translatable("item.dragonfly.mallet.goes", found.blocks().size()));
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
}
