package dev.dragonfly.api.device;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.device.DeviceBook;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Какие блоки что делают с конструкцией.
 *
 * <pre>{@code
 * // в onInitialize: вентилятор тянет туда, куда смотрит, пока включён
 * Devices.define(MyBlocks.FAN, (level, pos, state) ->
 * 		state.getValue(POWERED) ? Thrust.along(state.getValue(FACING)).newtons(40_000).fades(30) : null);
 * }</pre>
 *
 * <p>Дальше основа всё делает сама. Конструкцию собрали, раскололи, загрузили с диска, блок поставили, он сменил состояние или его блок-сущность
 * сказала игре {@code setChanged()} — она спросит снова, поэтому хранить и чинить нечего. Зависит сила от чего-то ещё — от соседа, от погоды, —
 * скажите {@link #changed}, когда оно сменится.
 *
 * <p>То же без кода — в датапаке, {@code data/<мод>/dragonfly/devices/*.json}. Что сказано там, важнее кода: так сборка настраивает чужой мод под
 * себя. Вне конструкции устройства молчат — все, кроме {@linkplain Surface лент}.
 */
public final class Devices {
	private Devices() {
	}

	/**
	 * Что делает этот блок. Звать из {@code onInitialize}; если о блоке уже говорили, прав последний.
	 *
	 * <p>Одного и того же блока спрашивают не чаще раза в тик, в конце тика сервера. Менять мир в ответе не надо.
	 */
	public static void define(Block block, Source source) {
		DeviceBook.define(block, source);
	}

	/** Устройство этого блока могло смениться, хотя сам он прежний. Осталось таким же — ничего не случится, поэтому звать можно хоть каждый тик. */
	public static void changed(Level level, BlockPos pos) {
		if (Constructs.at(level, pos) instanceof ServerConstruct ship) {
			ship.doubt(pos);
		} else if (level instanceof ServerLevel there && !Yard.contains(pos)) {
			ServerConstructs.of(there).road(pos);
		}
	}

	/**
	 * С какой силой устройство блока работает сейчас, Н: у тяги — вдоль неё, у крыла — поперёк него, у гироскопа — момент, Н·м. По ней жгут топливо,
	 * крутят винт и пускают огонь, особенно если сколько тянуть, решает штурвал. С точностью до шестнадцатой доли наибольшей, а у крыла — нынешней, но
	 * не меньше десяти ньютонов с блока². У игрока — то же, что на сервере.
	 *
	 * @return 0 — не работает, или такого здесь нет
	 */
	public static double force(Level level, BlockPos pos) {
		return force(level, pos, 0);
	}

	/** То же, если устройств у блока несколько. {@code which} — какое по счёту, с нуля. */
	public static double force(Level level, BlockPos pos, int which) {
		Construct ship = Constructs.at(level, pos);
		return ship == null ? 0 : ship.works().force(pos.asLong(), which);
	}

	/** Отвечает, что сейчас делает блок. */
	@FunctionalInterface
	public interface Source {
		/**
		 * @param pos место блока — во дворе, как и у любого другого
		 * @return {@code null} — ничего
		 */
		@Nullable Device device(ServerLevel level, BlockPos pos, BlockState state);
	}
}
