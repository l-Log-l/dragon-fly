package dev.dragonfly.client.render;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.mixin.ViewAreaAccessor;
import dev.dragonfly.construct.Patch;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

/**
 * Подмена картинки, когда блоки мира становятся конструкцией. Новые сетки и мир, и она собирают в фоне, каждый за своё время, и несколько
 * кадров на её месте не было бы ничего. Поэтому секции мира вокруг {@link Held держат} прежнюю картинку, пока не готовы все, а потом всё
 * сменяется в одном кадре. Обратную дорогу бережёт {@link Ghost}.
 *
 * <p>До тех пор прежний и свет мира: движок света не знает, что ламп здесь больше нет. Иначе сундук погас бы раньше фонаря над ним.
 */
public final class Swap {
	/** Секция мира. Пока её держат, новые сетки она собирает, но не показывает. */
	public interface Held {
		/** @return {@code false} — её держат так давно, что пора показать хоть что-нибудь новое */
		boolean dragonfly$hold(Swap swap, double now);

		/** Больше её не держит. Отпустили все — показывает последнее, что собрала. */
		void dragonfly$show(Swap swap);

		/** Её последняя сетка, показана она или нет. */
		SectionMesh dragonfly$last();
	}

	/** Дальше этого от её прежних блоков картинка мира не сменится, блоков: рядом открылись грани и ушли тени из углов. */
	private static final int REACH = 1;
	/** Дольше этого не ждёт, тиков: ничего — и света с соседними секциями мира, когда она уже поехала, а прежняя картинка осталась. */
	private static final int PATIENCE = 100, HURRY = 10;

	private final ClientLevel level;
	final Patch box;
	private final double since;
	/** Она сама и куски, которые успели от неё отвалиться. */
	private final List<ClientConstruct> ships = new ArrayList<>();
	/** Секции мира вокруг; {@code null} — ни одного кадра ещё не было. */
	private @Nullable List<Wait> waits;
	/** Клетки, где блоки сменились, и опустевшие секции: о них движку света ещё не сказано. */
	private final LongArrayList unlit = new LongArrayList();
	private final LongOpenHashSet emptied = new LongOpenHashSet();
	private boolean lit, over;

	/** @param box где в мире стояли её блоки, {@code now} — который теперь тик */
	public Swap(ClientLevel level, ClientConstruct ship, Patch box, double now) {
		this.level = level;
		this.box = box;
		since = now;
		add(ship);
	}

	private void add(ClientConstruct ship) {
		ships.add(ship);
		ship.model.hidden = true;
	}

	/** От {@code whole} отвалился кусок. Если её саму ещё не видно, их покажут вместе. */
	public void part(ClientConstruct whole, ClientConstruct piece) {
		if (ships.contains(whole)) {
			add(piece);
		}
	}

	/** Этой конструкции больше нет. */
	public void leave(ClientConstruct ship) {
		if (ships.remove(ship)) {
			ship.model.reveal();
			if (ships.isEmpty()) {
				show();
			}
		}
	}

	// свет

	/** В этой клетке мира сменился блок. {@code true} — движку света об этом скажут, когда сменится и картинка. */
	boolean keepsLight(BlockPos pos) {
		if (lit || !box.contains(pos)) {
			return false;
		}
		unlit.add(pos.asLong());
		emptied.add(SectionPos.asLong(pos));
		return true;
	}

	/** Рассказывает движку света обо всём, что от него утаили. Сосчитает он это в начале следующего кадра. */
	private void relight() {
		lit = true;
		LevelLightEngine light = level.getLightEngine();
		for (long section : emptied) {
			SectionPos at = SectionPos.of(section);
			LevelChunk chunk = level.getChunkSource().getChunkNow(at.x(), at.z());
			if (chunk != null) {
				light.updateSectionStatus(at, chunk.getSection(chunk.getSectionIndexFromSectionY(at.y())).hasOnlyAir());
			}
		}
		unlit.forEach(cell -> light.checkBlock(BlockPos.of(cell)));
	}

	// кадр

	/** Начало кадра. В самом первом мир ещё не успел показать, что блоков здесь больше нет. */
	void look(ViewArea area, double now) {
		if (waits == null) {
			hold(area, now);
		} else {
			settle();
		}
	}

	private void hold(ViewArea area, double now) {
		List<Wait> found = waits = new ArrayList<>();
		SectionPos eye = area.getCameraSectionPos();
		int far = area.getViewDistance();
		SectionPos low = SectionPos.of(box.low().offset(-REACH, -REACH, -REACH)), high = SectionPos.of(box.high().offset(REACH, REACH, REACH));
		SectionPos.betweenClosedStream(Math.max(low.x(), eye.x() - far), low.y(), Math.max(low.z(), eye.z() - far),
				Math.min(high.x(), eye.x() + far), high.y(), Math.min(high.z(), eye.z() + far)).forEach(at -> {
					SectionRenderDispatcher.RenderSection section = ((ViewAreaAccessor) area).dragonfly$section(at.asLong());
					// где показывать было нечего, там и держать нечего
					if (section != null && (section.getSectionMesh().hasRenderableLayers() || !section.getSectionMesh().getRenderableBlockEntities().isEmpty())
							&& ((Held) section).dragonfly$hold(this, now)) {
						found.add(new Wait(section, ((Held) section)::dragonfly$last));
					}
				});
	}

	/** Мир забрал готовые сетки, а новых ещё не заказал. */
	void settle() {
		waits.forEach(Wait::look);
	}

	/** Заказывает сетки секций, которых не видно: игра о них и не вспомнит, а стоит повернуть голову — мелькнули бы прежние. */
	void build(RenderRegionCache cache, long deadline) {
		ships.forEach(ship -> ship.model.prepare());
		for (Wait wait : waits) {
			if (!wait.over() && wait.section.isDirty() && System.nanoTime() < deadline) {
				wait.section.rebuildSectionAsync(cache);
				wait.section.setNotDirty();
			}
		}
	}

	/**
	 * Меняет картинку, если всё готово: в одном кадре отпускает свет, а в следующем, уже с новым, показывает остальное.
	 *
	 * @return сменилась ли она
	 */
	boolean finish(double now) {
		if (lit) {
			show();
		} else if (ready(now)) {
			relight();
		}
		return over;
	}

	/** Готово ли всё — или ждать больше нельзя. Пустого места не показывает и тогда: лучше на миг застыть, чем исчезнуть. */
	private boolean ready(double now) {
		double waited = now - since;
		if (waited > PATIENCE) {
			return true;
		}
		if (waited > HURRY && ships.stream().anyMatch(ClientConstruct::moving)) {
			return ships.stream().allMatch(ship -> ship.model.meshed());
		}
		return ships.stream().allMatch(ship -> ship.model.prepared()) && waits.stream().allMatch(Wait::over);
	}

	/** Сменилась ли уже картинка. */
	boolean over() {
		return over;
	}

	/** Меняет картинку прямо сейчас, что бы ни было готово. */
	public void show() {
		if (over) {
			return;
		}
		over = true;
		if (!lit) {
			relight();
		}
		if (waits != null) {
			waits.forEach(wait -> ((Held) wait.section).dragonfly$show(this));
		}
		ships.forEach(ship -> ship.model.reveal());
	}
}
