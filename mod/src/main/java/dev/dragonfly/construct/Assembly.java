package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/** Сборка: блоки мира становятся конструкцией. Они уезжают во двор, а на их месте в тот же тик появляется тело. */
public final class Assembly {
	private Assembly() {
	}

	/**
	 * Можно ли ему собирать, сажать, клеить и носить конструкции: {@link Tuning#BUILDERS}.
	 *
	 * @param who {@code null} — никто: сработал редстоун. Чей он, не узнать, поэтому под запретом и он
	 */
	public static void allow(@Nullable ServerPlayer who) throws AssemblyException {
		if (Tuning.BUILDERS.get() == Tuning.Who.OPERATORS && (who == null || !Clerk.may(who, Permissions.COMMANDS_GAMEMASTER))) {
			throw refusal("operators");
		}
	}

	/** Не слишком ли много их уже. Обломков это не касается: их не просят, они случаются. */
	static void fits(ServerLevel level) throws AssemblyException {
		int most = Tuning.MOST_CONSTRUCTS.get();
		if (most > 0 && ServerConstructs.count(level.getServer()) >= most) {
			throw refusal("too_many_constructs", most);
		}
	}

	/**
	 * Блоки коробки, которым есть куда ехать: не воздух, не жидкость и не коренная порода.
	 *
	 * @throws AssemblyException коробка длиннее, чем бывает конструкция, загружена не вся, или блоков в ней слишком много
	 */
	public static LongOpenHashSet box(ServerLevel level, BlockPos a, BlockPos b) throws AssemblyException {
		Patch box = Patch.of(a, b);
		if (box.longest() > 2 * Yard.REACH) {
			throw refusal("too_long", 2 * Yard.REACH);
		}
		LongOpenHashSet blocks = new LongOpenHashSet();
		Selection.box(level, box, Tuning.MOST_BLOCKS.get(), blocks);
		return blocks;
	}

	/**
	 * Собирает всё, что связано с этим блоком, кроме земли.
	 *
	 * @throws AssemblyException как у {@link #assemble}, а ещё — если связанного слишком много
	 */
	public static ServerConstruct launch(ServerLevel level, BlockPos start) throws AssemblyException {
		int most = Tuning.MOST_BLOCKS.get();
		Selection selection = new Selection(level, start, most);
		selection.grow(Integer.MAX_VALUE);
		if (selection.tooMany()) {
			throw refusal("too_many", most);
		}
		return assemble(level, selection.blocks());
	}

	/**
	 * Собирает конструкцию из этих блоков. Те, что держатся за землю или за что-то ещё, чего с собой не берут, остаются на месте.
	 *
	 * @throws AssemblyException блоков нет, они уже чья-то часть, не загружены, за границей мира или занимают слишком много места
	 */
	public static ServerConstruct assemble(ServerLevel level, LongOpenHashSet chosen) throws AssemblyException {
		fits(level);
		if (!loaded(level, chosen)) {
			throw refusal("not_loaded");
		}
		LongOpenHashSet blocks = new LongOpenHashSet(chosen);
		Selection.leave(level, blocks);
		if (blocks.isEmpty()) {
			throw refusal("nothing");
		}
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (LongIterator i = blocks.iterator(); i.hasNext(); ) {
			long pos = i.nextLong();
			lowX = Math.min(lowX, BlockPos.getX(pos));
			lowY = Math.min(lowY, BlockPos.getY(pos));
			lowZ = Math.min(lowZ, BlockPos.getZ(pos));
			highX = Math.max(highX, BlockPos.getX(pos));
			highY = Math.max(highY, BlockPos.getY(pos));
			highZ = Math.max(highZ, BlockPos.getZ(pos));
		}
		if (Math.max(highX - lowX, highZ - lowZ) > 2 * Yard.REACH) {
			throw refusal("too_long", 2 * Yard.REACH);
		}
		if (Yard.contains(highX)) {
			throw refusal("already");
		}
		if (!level.getWorldBorder().isWithinBounds(lowX, lowZ) || !level.getWorldBorder().isWithinBounds(highX, highZ)) {
			throw refusal("beyond");
		}
		ServerConstructs constructs = ServerConstructs.of(level);
		int plot = constructs.freePlot();
		if (plot < 0) {
			throw refusal("no_room");
		}
		Cargo cargo = new Cargo(level, blocks);
		if (cargo.isEmpty()) {
			throw refusal("nothing");
		}
		BlockPos anchor = new BlockPos(anchor(lowX, highX), anchor(lowY, highY), anchor(lowZ, highZ));
		ServerConstruct construct = constructs.create(plot, Frame.at(anchor.getX(), anchor.getY(), anchor.getZ()), cargo.columns(anchor));
		cargo.settle(constructs, construct, anchor);
		constructs.tell(construct);
		constructs.lifted(construct, Patch.around(cargo.cells()));
		Waters.launch(constructs, construct, cargo);
		cargo.announce();
		// конструкция — всегда одно целое: что с остальным не связано, тут же станет отдельным
		constructs.orders().doubt(construct.id);
		return construct;
	}

	/**
	 * Что станет нулём конструкции, если блоки занимают отсюда досюда: она ляжет посередине и в наименьшем числе секций. Ящик, поставленный
	 * на угол, занял бы их восемь, а с ними восемь сеток и четыре чанка, — вместо одной.
	 */
	static int anchor(int low, int high) {
		int size = high - low + 1, sections = size + 15 >> 4;
		return low - (sections * 16 - size >> 1) + (sections >> 1) * 16;
	}

	/** Здесь ли и блоки, и всё, что на них висит: рамки игра загружает позже самого чанка. */
	private static boolean loaded(ServerLevel level, LongOpenHashSet blocks) {
		LongOpenHashSet columns = new LongOpenHashSet();
		blocks.forEach(pos -> columns.add(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4)));
		return columns.longStream().allMatch(level::areEntitiesLoaded);
	}

	static AssemblyException refusal(String why, Object... parts) {
		return new AssemblyException(Component.translatable("construct.dragonfly.refusal." + why, parts));
	}
}
