package dev.dragonfly.block;

import dev.dragonfly.engine.protocol.Boxes;
import dev.dragonfly.engine.protocol.Orders;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlimeBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Что движок знает о состоянии блока: форма и жидкость — от самого блока, вещество — от {@link Materials}. Считается один раз, при
 * первой встрече.
 *
 * @param mass     кг
 * @param stick    кПа
 * @param strength кДж, которые нужны, чтобы его разрушить
 * @param dynamic  форма зависит от места: её спрашивают у каждого такого блока отдельно
 * @param binds    формы сейчас нет, а соседи за него держатся: открытая калитка
 */
public record BlockTraits(Boxes shape, float friction, float bounce, float stick, float strength, float mass, int fluid, int amount, boolean falling,
		boolean solid, boolean tight, boolean dynamic, boolean binds) {
	/** Прочность того, что не ломается никогда. */
	public static final float UNBREAKABLE = Float.MAX_VALUE;
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/blocks");
	/** Доля блока: форма движка — в 1/256. */
	private static final int PARTS = 256;
	/** Скользкость обычного блока и трение камня, у которого она такая. */
	private static final float SLIPPERY = 0.6f, FRICTION = 0.65f;
	/** Взрывоустойчивость камня. */
	private static final float RESISTANCE = 6;

	private static volatile AtomicReferenceArray<BlockTraits> known = new AtomicReferenceArray<>(0);

	/** Забывает посчитанное: сменились датапаки. */
	public static void forget() {
		known = new AtomicReferenceArray<>(Block.BLOCK_STATE_REGISTRY.size());
	}

	public static BlockTraits of(int id) {
		if (known.length() <= id) {
			forget();
		}
		AtomicReferenceArray<BlockTraits> all = known;
		BlockTraits traits = all.get(id);
		if (traits == null) {
			traits = find(Block.stateById(id));
			all.set(id, traits);
		}
		return traits;
	}

	private static BlockTraits find(BlockState state) {
		Block block = state.getBlock();
		VoxelShape shape = shape(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		FluidState fluid = state.getFluidState();
		Materials.Made made = Materials.of(state, shape.isEmpty());
		Materials.Material material = made.material();
		float taken = state.isAir() || state.liquid() ? 0 : volume(outline(state, shape)), filled = made.fill() * taken;
		// вода, которую везут с собой блоками, весит как вода; натёкшую в трюм движок взвешивает сам
		float water = fluid.isEmpty() ? 0 : Fluids.mass(fluid) * Math.max(1 - taken, 0);
		// к чему не липнет слизь на поршне, к тому не липнет ничего: глазурь гладкая
		float stick = state.getPistonPushReaction() == PushReaction.PUSH_ONLY ? -1 : material.stick();
		return new BlockTraits(boxes(shape), friction(block, made), material.bounce(), stick, strength(block, made, filled), material.density() * filled + water,
				Fluids.kind(fluid), fluid.getAmount(), fluid.hasProperty(FlowingFluid.FALLING) && fluid.getValue(FlowingFluid.FALLING), state.blocksMotion(),
				!state.blocksMotion() && !FlowingFluid.canHoldAnyFluid(state), block.hasDynamicShape(), shape.isEmpty() && binds(block));
	}

	/** Бывает ли этот блок твёрдым: такой держит соседей, что бы с ним сейчас ни было. Факел и трава не бывают. */
	private static boolean binds(Block block) {
		return block.getStateDefinition().getPossibleStates().stream().anyMatch(state -> !shape(state, EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
	}

	/** Блок мода сам говорит, что он скользкий: это вернее догадки, из чего он. */
	private static float friction(Block block, Materials.Made made) {
		return made.named() || block.getFriction() == SLIPPERY ? made.material().friction() : FRICTION * Math.max(0, 1 - block.getFriction()) / (1 - SLIPPERY);
	}

	/** Блок мода, который плохо берут взрывы, и об удар ломается труднее. */
	private static float strength(Block block, Materials.Made made, float filled) {
		if (block.defaultDestroyTime() < 0 || made.material().strength() >= Materials.FOREVER) {
			return UNBREAKABLE;
		}
		return made.material().strength() * filled * (made.named() ? 1 : Math.max(1, block.getExplosionResistance() / RESISTANCE));
	}

	/** Контур: по нему, а не по столкновению, видно, сколько в блоке вещества. У забора столкновение выше самого забора. */
	private static VoxelShape outline(BlockState state, VoxelShape collision) {
		try {
			return state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		} catch (RuntimeException odd) {
			return collision;
		}
	}

	private static float volume(VoxelShape shape) {
		double[] volume = {0};
		shape.forAllBoxes((x1, y1, z1, x2, y2, z2) -> volume[0] += (x2 - x1) * (y2 - y1) * (z2 - z1));
		return (float) volume[0];
	}

	/** Форма блока на его месте. Ошибка в чужом блоке не роняет мир: блок останется целым кубом. */
	static VoxelShape shape(BlockState state, BlockGetter level, BlockPos pos) {
		try {
			return state.getCollisionShape(level, pos, CollisionContext.empty());
		} catch (RuntimeException odd) {
			LOG.warn("{} не сказал свою форму, считаю его целым", state, odd);
			return Shapes.block();
		}
	}

	static Boxes boxes(VoxelShape shape) {
		if (shape.isEmpty()) {
			return Boxes.EMPTY;
		}
		if (shape == Shapes.block()) {
			return Boxes.CUBE;
		}
		short[][] corners = {new short[24]};
		int[] size = {0};
		shape.forAllBoxes((x1, y1, z1, x2, y2, z2) -> {
			if (size[0] == corners[0].length) {
				corners[0] = Arrays.copyOf(corners[0], size[0] * 2);
			}
			for (double corner : new double[] {x1, y1, z1, x2, y2, z2}) {
				corners[0][size[0]++] = (short) Math.clamp(Math.round(corner * PARTS), Short.MIN_VALUE, Short.MAX_VALUE);
			}
		});
		return new Boxes(Arrays.copyOf(corners[0], size[0]));
	}

	void tell(Orders orders, int id) {
		orders.state(id, shape, friction, bounce, stick, strength, mass, fluid, amount, falling, solid, tight, binds);
	}
}
