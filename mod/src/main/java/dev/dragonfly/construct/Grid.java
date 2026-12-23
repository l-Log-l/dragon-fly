package dev.dragonfly.construct;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Клетки палубы или мира, в которых видно и чужие блоки: с палубы — пирс, скалу и соседний корабль, с земли — корабли. Свои блоки стоят
 * точно по клеткам, а от чужих в клетке то, что в её середине.
 */
public final class Grid {
	private static final Rotation[] TURNS = Rotation.values();

	/** Чужая конструкция. */
	private record Other(Construct ship, Reader blocks, Rotation turn, double lean) {
	}

	private final Level level;
	/** Чьи это клетки; {@code null} — мира. */
	private final @Nullable Construct deck;
	private final Reader own, world;
	private final Rotation turn;
	private final double lean;
	private final List<Other> others;
	/** Есть ли в округе хоть что-то, кроме воздуха, у мира и хоть у кого-то — вода. */
	private final boolean land, wet;

	/** Чей блок в последней клетке, где он стоит на самом деле и где её середина у него. */
	private @Nullable Construct owner;
	private int ownerX, ownerY, ownerZ;
	private double height;
	private double steep;

	private static final Vec3 UP = new Vec3(0, 1, 0);

	private Grid(Level level, @Nullable Construct deck, List<? extends Construct> near, boolean land) {
		this.level = level;
		this.deck = deck;
		this.land = land;
		own = new Reader(level, deck);
		world = deck == null ? own : new Reader(level, null);
		int quarter = deck == null ? 0 : Placement.quarter(deck.frame()).ordinal();
		turn = TURNS[-quarter & 3];
		Vec3 up = deck == null ? UP : deck.frame().turnOut(UP);
		lean = up.y;
		boolean wet = deck != null && deck.wet();
		others = new ArrayList<>(near.size());
		for (Construct ship : near) {
			if (ship != deck) {
				others.add(new Other(ship, new Reader(level, ship), TURNS[Placement.quarter(ship.frame()).ordinal() - quarter & 3], up.dot(ship.frame().turnOut(UP))));
				wet |= ship.wet();
			}
		}
		this.wet = wet;
	}

	/** @param area где в мире эти клетки могут понадобиться */
	static Grid of(Level level, @Nullable Construct deck, AABB area) {
		return new Grid(level, deck, Constructs.of(level).near(area), deck == null || inhabited(level, area));
	}

	/** Клетки вокруг этой — там, где она сама. */
	public static Grid around(Level level, BlockPos cell) {
		Construct deck = Constructs.at(level, cell);
		AABB near = new AABB(cell).inflate(1);
		return of(level, deck, deck == null ? near : deck.toWorld(near));
	}

	/** Есть ли в этой коробке мира хоть один его блок. */
	private static boolean inhabited(Level level, AABB area) {
		int low = Mth.floor(area.minY), high = Mth.floor(area.maxY);
		for (int x = Mth.floor(area.minX) >> 4; x <= Mth.floor(area.maxX) >> 4; x++) {
			for (int z = Mth.floor(area.minZ) >> 4; z <= Mth.floor(area.maxZ) >> 4; z++) {
				var chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk != null && low <= level.getMaxY() && high >= level.getMinY() && !chunk.isYSpaceEmpty(low & ~15, high)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Блок в этой клетке. */
	public BlockState at(int x, int y, int z) {
		owner = deck;
		ownerX = x;
		ownerY = y;
		ownerZ = z;
		BlockState mine = own.at(x, y, z);
		if (deck == null ? mine.blocksMotion() || others.isEmpty() : !mine.isAir() || !land && !wet && others.isEmpty()) {
			return mine;
		}
		double middleX = x + 0.5, middleY = y + 0.5, middleZ = z + 0.5;
		if (deck != null) {
			Vec3 middle = deck.toWorld(middleX, middleY, middleZ);
			middleX = middle.x;
			middleY = middle.y;
			middleZ = middle.z;
		}
		int wildX = Mth.floor(middleX), wildY = Mth.floor(middleY), wildZ = Mth.floor(middleZ);
		BlockState wild = deck == null ? mine : land ? world.at(wildX, wildY, wildZ) : Reader.AIR;
		if (deck != null && wild.blocksMotion()) {
			return foreign(null, wildX, wildY, wildZ, middleY, lean, wild, turn);
		}
		boolean inside = deck != null;
		for (int i = 0; i < others.size(); i++) {
			Other other = others.get(i);
			if (!other.ship.bounds().contains(middleX, middleY, middleZ)) {
				continue;
			}
			inside = true;
			Vec3 at = other.ship.toYard(middleX, middleY, middleZ);
			int shipX = Mth.floor(at.x), shipY = Mth.floor(at.y), shipZ = Mth.floor(at.z);
			BlockState theirs = other.blocks.at(shipX, shipY, shipZ);
			if (!theirs.isAir()) {
				return foreign(other.ship, shipX, shipY, shipZ, at.y, other.lean, theirs, other.turn);
			}
		}
		FluidState sea = wild.getFluidState();
		if (inside && (wet || !sea.isEmpty())) {
			// море не стоит в трюме, зато вода есть там, куда натекла, хотя блоков у неё нет
			FluidState fluid = Depths.at(level, new BlockPos(wildX, wildY, wildZ), middleX, middleY, middleZ, sea);
			if (fluid != sea) {
				return fluid.isEmpty() ? Reader.AIR : fluid.getType().defaultFluidState().createLegacyBlock();
			}
		}
		return deck == null || wild.isAir() ? wild : foreign(null, wildX, wildY, wildZ, middleY, lean, wild, turn);
	}

	private BlockState foreign(@Nullable Construct owner, int x, int y, int z, double height, double steep, BlockState state, Rotation turn) {
		this.owner = owner;
		ownerX = x;
		ownerY = y;
		ownerZ = z;
		this.height = height;
		this.steep = steep;
		return turn == Rotation.NONE ? state : state.rotate(turn);
	}

	/** Чужой ли блок был в последней клетке. */
	boolean alien() {
		return owner != deck;
	}

	/** Где на самом деле стоит блок, который виден в этой клетке. */
	public BlockPos source(int x, int y, int z) {
		at(x, y, z);
		return new BlockPos(ownerX, ownerY, ownerZ);
	}

	/**
	 * На какой высоте в этой клетке пол — верх блока под ней. Чужой блок стоит не по клеткам, поэтому и пол у него посреди клетки.
	 *
	 * @param plain что решила бы сама игра: так и есть, если блок свой
	 */
	double floor(int x, int y, int z, double plain) {
		at(x, y - 1, z);
		if (owner == deck || steep < Placement.UPRIGHT) {
			return plain;
		}
		BlockPos source = new BlockPos(ownerX, ownerY, ownerZ);
		VoxelShape shape = level.getBlockState(source).getCollisionShape(level, source);
		return shape.isEmpty() ? plain : y - 0.5 + (ownerY + shape.max(Direction.Axis.Y) - height) / steep;
	}
}
