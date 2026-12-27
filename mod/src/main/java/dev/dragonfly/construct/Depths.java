package dev.dragonfly.construct;

import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.objects.Reference2ObjectArrayMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Какая жидкость в этом месте мира на самом деле. Море остаётся морем и там, где в нём стоит корабль, но в трюме его нет. Зато вода есть
 * там, куда она натекла, и в бассейне на палубе, хотя для мира в этой клетке воздух.
 *
 * <p>Ответ — такой же {@link FluidState}, как у самой игры, и дальше работают её правила: кто плывёт, кто тонет, кого жжёт лава.
 */
public final class Depths {
	/** Мельче этого — просто мокрый пол, блоков. */
	static final double SHALLOW = 1 / 64.0;
	/** Шаг за грань клетки, блоков. */
	private static final double NUDGE = 1e-4;
	private static final FluidState DRY = Fluids.EMPTY.defaultFluidState();

	/** Жидкость в клетке, где её блока нет: натёкшая в отсек, бассейн с палубы, море вокруг блоков корабля. */
	private static final class Felt extends FluidState {
		private final @Nullable Construct construct;
		private final float height;
		/** Высота поверхности в мире. */
		private final double top;
		private final Vec3 flow;

		private Felt(FluidState like, @Nullable Construct construct, double height, double top, Vec3 flow) {
			super(like.getType(), like.getValues() instanceof Reference2ObjectArrayMap<Property<?>, Comparable<?>> values ? values
					: new Reference2ObjectArrayMap<>(like.getValues()), null);
			this.construct = construct;
			this.height = (float) height;
			this.top = top;
			this.flow = flow;
		}

		@Override
		public float getHeight(BlockGetter level, BlockPos pos) {
			return height;
		}

		@Override
		public float getOwnHeight() {
			return height;
		}

		@Override
		public Vec3 getFlow(BlockGetter level, BlockPos pos) {
			return flow;
		}

		/** Сломают под водой блок корабля — воды на его месте больше не станет. */
		@Override
		public BlockState createLegacyBlock() {
			return Blocks.AIR.defaultBlockState();
		}

		/** Сама игра хранит формы всех состояний, что ей встретились, а таких, как это, — без счёта. */
		@Override
		public VoxelShape getShape(BlockGetter level, BlockPos pos) {
			return Shapes.box(0, 0, 0, 1, Math.clamp(height, 1e-3, 1), 1);
		}
	}

	/** Двор, где видна только жидкость самих блоков. Своя вода лежит одинаково, где бы ни был корабль, и вопрос о ней не ведёт к вопросу о море. */
	private record Still(Level level) implements BlockGetter {
		@Override
		public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
			return level.getBlockEntity(pos);
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return level.getBlockState(pos);
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return own(level, pos);
		}

		@Override
		public int getHeight() {
			return level.getHeight();
		}

		@Override
		public int getMinY() {
			return level.getMinY();
		}
	}

	private Depths() {
	}

	/** Чья это вода; {@code null} — мира. */
	public static @Nullable Construct owner(FluidState fluid) {
		return fluid instanceof Felt felt ? felt.construct : null;
	}

	/** Жидкость в точке. {@code cell} — клетка мира, где она лежит, {@code world} — что в этой клетке у самого мира. */
	public static FluidState at(Level level, BlockPos cell, double x, double y, double z, FluidState world) {
		return find(level, cell, x, y, z, false, world, null);
	}

	/** Жидкость в одной клетке мира для того, кто занимает эту коробку. */
	public static FluidState around(Level level, BlockPos cell, AABB box, FluidState world) {
		return around(level, cell, box, false, world);
	}

	/** То же, но до самой поверхности, даже если она выше клетки: лодка ищет, на чём ей лежать. */
	public static FluidState deep(Level level, BlockPos cell, AABB box, FluidState world) {
		return around(level, cell, box, true, world);
	}

	private static FluidState around(Level level, BlockPos cell, AABB box, boolean whole, FluidState world) {
		if (Constructs.of(level).isEmpty()) {
			return world;
		}
		// о клетке судят по низу той части коробки, что в ней: выше поверхность, если она есть, найдётся сама
		double bottom = Math.max(box.minY, cell.getY()), tall = Math.min(box.maxY, cell.getY() + 1) - bottom;
		return find(level, cell, middle(box.minX, box.maxX, cell.getX()), bottom + (tall > 0 ? Math.min(tall / 2, SHALLOW) : SHALLOW), middle(box.minZ, box.maxZ, cell.getZ()),
				whole, world, null);
	}

	private static double middle(double low, double high, int cell) {
		return (Math.max(low, cell) + Math.min(high, cell + 1)) / 2;
	}

	/** @param except эту конструкцию не спрашивать */
	private static FluidState find(Level level, BlockPos cell, double x, double y, double z, boolean whole, FluidState world, @Nullable Construct except) {
		Constructs<?> constructs = Constructs.of(level);
		if (constructs.isEmpty()) {
			return world;
		}
		if (Yard.contains(cell)) {
			// мерка здесь двора, а поверхность ровна в мире, поэтому выше она точки или нет, решают сразу
			return world instanceof Felt felt && felt.top <= Constructs.toWorld(level, x, y, z).y ? DRY : world;
		}
		var near = constructs.over(x, z);
		boolean any = !world.isEmpty();
		for (int i = 0; i < near.size() && !any; i++) {
			any = near.get(i).wet();
		}
		if (!any) {
			return world;
		}
		FluidState found = null;
		double least = Double.MAX_VALUE;
		for (Construct construct : near) {
			AABB box = construct.box();
			// шлюпка в трюме корабля: в ней решает она, а не он
			double size = box.getXsize() * box.getYsize() * box.getZsize();
			FluidState here = construct != except && size < least && construct.bounds().contains(x, y, z) ? inside(construct, cell.getY(), x, y, z, whole) : null;
			if (here != null) {
				found = here;
				least = size;
			}
		}
		return found == null ? world : found;
	}

	/** Жидкость в этой точке конструкции; {@code null} — точка снаружи. */
	private static @Nullable FluidState inside(Construct construct, int bottom, double x, double y, double z, boolean whole) {
		Vec3 local = construct.frame().in(x, y, z);
		if (!construct.box().contains(local)) {
			return null;
		}
		int cellX = Mth.floor(local.x), cellY = Mth.floor(local.y), cellZ = Mth.floor(local.z);
		int place = construct.rooms().at(cellX, cellY, cellZ);
		Rooms.Fill fill = construct.rooms().fill(place);
		double surface = fill == null ? Double.NEGATIVE_INFINITY : construct.surface(fill);
		if (construct.pools()) {
			Still still = new Still(construct.level());
			BlockPos pos = construct.zero.offset(cellX, cellY, cellZ);
			FluidState own = still.getFluidState(pos);
			if (!own.isEmpty() && local.y - cellY < own.getHeight(still, pos)) {
				double top = rise(construct, still, own.getType(), x, y, z, bottom + (whole ? 2 : 1));
				if (top >= surface) {
					return new Felt(own, construct, top - bottom, top, construct.frame().turnOut(own.getFlow(still, pos)));
				}
			}
		}
		if (surface > y) {
			return new Felt(fill.fluid().defaultFluidState(), construct, whole ? surface - bottom : Math.min(surface - bottom, 1), surface, Vec3.ZERO);
		}
		return place == Rooms.OUT ? null : DRY;
	}

	/** Докуда вверх от точки тянется жидкость, в которой она лежит. Накренился бассейн — накренилась и вода в нём: она из блоков. */
	private static double rise(Construct construct, Still still, Fluid fluid, double x, double y, double z, double most) {
		Vec3 up = construct.frame().turnIn(new Vec3(0, 1, 0)), at = construct.toYard(x, y, z);
		double risen = 0;
		while (y + risen < most) {
			Vec3 here = at.add(up.scale(risen + NUDGE));
			BlockPos pos = BlockPos.containing(here);
			FluidState state = still.getFluidState(pos);
			double height = state.getType().isSame(fluid) ? state.getHeight(still, pos) : 0;
			if (here.y - pos.getY() >= height) {
				break;
			}
			double out = Double.MAX_VALUE;
			for (Direction.Axis axis : Direction.Axis.VALUES) {
				double way = up.get(axis), side = pos.get(axis) + (way > 0 ? axis == Direction.Axis.Y ? height : 1 : 0);
				if (Math.abs(way) > 1e-9) {
					out = Math.min(out, (side - here.get(axis)) / way);
				}
			}
			risen += Math.max(out, 0) + NUDGE;
		}
		return Math.min(y + risen, most);
	}

	/** Жидкость, которая в этой клетке двора стоит блоком или внутри блока. */
	static FluidState own(Level level, BlockPos yard) {
		return level.getBlockState(yard).getFluidState();
	}

	/** Блока у этой жидкости нет: она в этой клетке лишь потому, что корабль сейчас здесь или что она в него натекла. */
	public static boolean lent(FluidState fluid) {
		return fluid instanceof Felt;
	}

	/**
	 * Жидкость в клетке двора: своя или та, в которой эта клетка оказалась, — натёкшая в отсек или море у борта. Так на вопрос о клетке
	 * корабля отвечает сама игра, поэтому грядка у залитого трюма влажная, а коралл на днище жив.
	 */
	public static FluidState within(Level level, BlockPos yard) {
		FluidState own = own(level, yard);
		Construct construct = own.isEmpty() ? Constructs.at(level, yard) : null;
		FluidState lent = construct == null ? null : lent(construct, yard, SHALLOW);
		return lent == null ? own : lent;
	}

	/** Жидкость, которая зашла в эту клетку двора на такую глубину; {@code null} — там сухо, целый блок или своя вода. */
	static @Nullable FluidState lent(Construct construct, BlockPos yard, double deep) {
		BlockState state = construct.level().getBlockState(yard);
		return state.getFluidState().isEmpty() && FlowingFluid.canHoldAnyFluid(state) ? over(construct, yard, deep) : null;
	}

	/** То же, что бы в этой клетке ни стояло. */
	static @Nullable FluidState over(Construct construct, BlockPos yard, double deep) {
		int place = construct.room(yard);
		Rooms.Fill fill = construct.rooms().fill(place);
		if (place != Rooms.OUT && fill == null) {
			return null;
		}
		Vec3 at = keel(construct, yard);
		double low = at.y, y = low + deep;
		if (fill != null) {
			double surface = construct.surface(fill);
			return surface > y ? new Felt(fill.fluid().defaultFluidState(), construct, Math.min(surface - low, 1), surface, Vec3.ZERO) : null;
		}
		// снаружи — то же, что и в мире; а корабль этот сам может стоять в чьём-нибудь трюме. Своя вода не в счёт: она в других его клетках
		Level level = construct.level();
		BlockPos cell = BlockPos.containing(at.x, y, at.z);
		FluidState sea = find(level, cell, at.x, y, at.z, false, level.getFluidState(cell), construct);
		double surface = sea.isEmpty() ? y : cell.getY() + sea.getHeight(level, cell);
		return surface > y ? new Felt(sea, owner(sea), Math.min(surface - low, 1), surface, construct.frame().turnIn(sea.getFlow(level, cell))) : null;
	}

	/** Под серединой клетки двора, на высоте самой нижней её точки. */
	private static Vec3 keel(Construct construct, BlockPos yard) {
		Vec3 up = construct.frame().turnIn(new Vec3(0, 1, 0));
		return construct.toWorld(yard.getX() + 0.5, yard.getY() + 0.5, yard.getZ() + 0.5).subtract(0, (Math.abs(up.x) + Math.abs(up.y) + Math.abs(up.z)) / 2, 0);
	}

	/**
	 * Где на самом деле лежит жидкость, что зашла в эту клетку двора снаружи: клетка моря, а если корабль стоит в залитом трюме другого —
	 * клетка того, другого. {@code null} — снаружи сюда ничего не зашло.
	 */
	static @Nullable BlockPos source(Level level, BlockPos yard) {
		Construct construct = Constructs.at(level, yard);
		FluidState here = construct == null ? DRY : within(level, yard);
		Construct owner = owner(here);
		if (!lent(here) || owner == construct) {
			return null;
		}
		Vec3 at = keel(construct, yard).add(0, SHALLOW, 0);
		return BlockPos.containing(owner == null ? at : owner.toYard(at));
	}

	/** Налитое в отсек, если оно достаёт до этой клетки двора. */
	static Rooms.@Nullable Fill reach(Level level, BlockPos yard) {
		Construct construct = Constructs.at(level, yard);
		Rooms.Fill fill = construct == null ? null : construct.rooms().fill(construct.room(yard));
		return fill != null && reaches(construct, construct.surface(fill), yard) ? fill : null;
	}

	/** Зашла ли жидкость с такой поверхностью в эту клетку двора настолько, чтобы её там можно было взять. */
	static boolean reaches(Construct construct, double surface, BlockPos yard) {
		return surface > construct.toWorld(new AABB(yard)).minY + SHALLOW;
	}

	/** Клетка с такой жидкостью без блока: этот блок двора стоит в ней или вплотную к ней. {@code null} — рядом сухо. */
	public static @Nullable BlockPos beside(Level level, BlockPos yard, TagKey<Fluid> type) {
		if (holds(level, yard, type)) {
			return yard;
		}
		for (Direction side : Direction.values()) {
			if (holds(level, yard.relative(side), type)) {
				return yard.relative(side);
			}
		}
		return null;
	}

	private static boolean holds(Level level, BlockPos yard, TagKey<Fluid> type) {
		FluidState fluid = Yard.contains(yard) ? within(level, yard) : DRY;
		return lent(fluid) && fluid.is(type);
	}

	/** Конструкция, внутри корпуса которой лежит эта точка мира: моря там нет, и ничего из того, что в нём растёт. */
	public static @Nullable Construct hull(Level level, double x, double y, double z) {
		for (Construct construct : Constructs.of(level).over(x, z)) {
			if (construct.bounds().contains(x, y, z)) {
				Vec3 local = construct.frame().in(x, y, z);
				if (construct.rooms().at(Mth.floor(local.x), Mth.floor(local.y), Mth.floor(local.z)) != Rooms.OUT) {
					return construct;
				}
			}
		}
		return null;
	}

	/** Блок, внутри которого оказался тот, кто в этой точке мира: в трюме и в бассейне — блок конструкции, а не моря. */
	public static BlockState block(Level level, double x, double y, double z, BlockState world) {
		for (Construct construct : Constructs.of(level).over(x, z)) {
			if (construct.bounds().contains(x, y, z) && (construct.pools() || !world.getFluidState().isEmpty())) {
				BlockPos pos = BlockPos.containing(construct.toYard(x, y, z));
				BlockState state = level.getBlockState(pos);
				if (!state.getFluidState().isEmpty() || construct.room(pos) != Rooms.OUT) {
					return state;
				}
			}
		}
		return world;
	}

	/** Везёт ли кто-нибудь такую жидкость через эти клетки мира. */
	public static boolean aboard(Level level, BlockPos low, BlockPos high, TagKey<Fluid> type) {
		boolean any = false;
		for (Construct construct : Constructs.of(level).near(AABB.encapsulatingFullBlocks(low, high))) {
			any |= construct.wet();
		}
		if (any) {
			for (BlockPos cell : BlockPos.betweenClosed(low, high)) {
				if (at(level, cell, cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5, DRY).is(type)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Задевает ли эта коробка мира хоть какую-нибудь жидкость. */
	public static boolean wet(Level level, AABB box) {
		for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(box.minX), Mth.floor(box.minY), Mth.floor(box.minZ), Mth.ceil(box.maxX) - 1, Mth.ceil(box.maxY) - 1, Mth.ceil(box.maxZ) - 1)) {
			if (!around(level, pos, box, level.getFluidState(pos)).isEmpty()) {
				return true;
			}
		}
		return false;
	}
}
