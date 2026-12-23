package dev.dragonfly.construct;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Молния и корабли: она бьёт в мачту и палубу, идёт на громоотвод, а что делать дальше — решает сама игра, но с блоками корабля. */
public final class Storm {
	/** На столько громоотвод притягивает молнию, блоков. */
	private static final int ROD = 128;
	/** Молния стоит в клетке мира, а палуба — где придётся: блок под ней ищут от и до. */
	private static final double ABOVE = 1, BELOW = 1.5;

	/** Куда она метит. {@code cell} — клетка мира, которую об этом знает игра. */
	private record Aim(BlockPos cell, Vec3 at, BlockState state) {
	}

	private final ServerLevel level;
	private @Nullable Aim aim;

	Storm(ServerLevel level) {
		this.level = level;
	}

	/** Молния летит в этот столбец мира; {@code ground} — клетка над его последним блоком. Возвращает ту, куда она попадёт. */
	public BlockPos over(BlockPos ground) {
		Sky.Roof roof = Sky.roof(level, ground.getX() + 0.5, ground.getZ() + 0.5, ground.getY());
		aim = roof == null ? null : new Aim(roof.above(), new Vec3(roof.x(), roof.height(), roof.z()), roof.state());
		return aim == null ? ground : aim.cell;
	}

	/** Громоотвод ближе того, что нашёлся в мире, — на корабле. */
	public Optional<BlockPos> rod(Optional<BlockPos> found, BlockPos center) {
		// свой громоотвод мира, над которым завис корабль, молнии уже не виден
		found = found.filter(level::canSeeSky);
		double least = found.map(center::distSqr).orElse((double) ROD * ROD);
		Vec3 from = Vec3.atLowerCornerOf(center), tip = null;
		BlockState state = null;
		for (ServerConstruct ship : ServerConstructs.of(level).all()) {
			if (ship.bounds().distanceToSqr(from) >= least) {
				continue;
			}
			for (long column : ship.columns()) {
				for (PoiRecord rod : level.getPoiManager().getInChunk(type -> type.is(PoiTypes.LIGHTNING_ROD), new ChunkPos(column), PoiManager.Occupancy.ANY).toList()) {
					Vec3 top = ship.toWorld(Vec3.atCenterOf(rod.getPos())).add(0, 0.5, 0);
					if (top.distanceToSqr(from) < least && bare(ship, rod.getPos(), top)) {
						least = top.distanceToSqr(from);
						tip = top;
						state = level.getBlockState(rod.getPos());
					}
				}
			}
		}
		if (tip == null) {
			return found;
		}
		aim = new Aim(BlockPos.containing(tip.x, tip.y + 0.5, tip.z), tip, state);
		return Optional.of(aim.cell);
	}

	/** Нет ли над громоотводом ничего. */
	private boolean bare(ServerConstruct own, BlockPos rod, Vec3 top) {
		if (level.getHeight(Heightmap.Types.WORLD_SURFACE, BlockPos.containing(top).getX(), BlockPos.containing(top).getZ()) > top.y) {
			return false;
		}
		for (Construct ship : ServerConstructs.of(level).over(top.x, top.z)) {
			if (ship.bounds().maxY > top.y && new Plumb(ship, top.x, top.z).find(top.y, ship.bounds().maxY + 1, (state, plumb) -> ship != own || !plumb.yard().equals(rod))) {
				return false;
			}
		}
		return true;
	}

	/** Место удара: точно по палубе, а не по углу клетки мира. */
	public Vec3 strike(BlockPos cell, Vec3 at) {
		return aim != null && aim.cell.equals(cell) ? aim.at : at;
	}

	/** Во что она ударит: по громоотводу игра узнаёт, что всадников-скелетов тут не будет. */
	public BlockState target(BlockPos cell, BlockState world) {
		return aim != null && aim.cell.equals(cell) ? aim.state : world;
	}

	// уже ударила

	/** Блок корабля, в который ударила молния из этой точки; {@code null} — она ударила в мир. */
	private static @Nullable Plumb hit(Level level, Vec3 bolt, BlockPos world) {
		Plumb found = null;
		if (level.getBlockState(world).isAir() || Depths.hull(level, bolt.x, world.getY() + 0.5, bolt.z) != null) {
			for (Construct ship : Constructs.of(level).over(bolt.x, bolt.z)) {
				Plumb plumb = new Plumb(ship, bolt.x, bolt.z);
				if (plumb.find(bolt.y + ABOVE, bolt.y - BELOW, Plumb.ANY) && (found == null || plumb.height() > found.height())) {
					found = plumb;
				}
			}
		}
		return found;
	}

	/** Блок, в который ударила молния. {@code world} — что думает об этом игра. */
	public static BlockPos struck(Level level, Vec3 bolt, BlockPos world) {
		Plumb hit = hit(level, bolt, world);
		return hit == null ? world : hit.yard();
	}

	/** Клетка, где загорится огонь: на палубе — над тем блоком, в который ударило. */
	public static BlockPos fire(Level level, Vec3 bolt, BlockPos world) {
		Plumb hit = hit(level, bolt, BlockPos.containing(bolt.x, bolt.y - 1e-6, bolt.z));
		return hit == null ? world : hit.before();
	}
}
