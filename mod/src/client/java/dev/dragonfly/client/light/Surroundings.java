package dev.dragonfly.client.light;

import dev.dragonfly.block.BlockTraits;
import dev.dragonfly.engine.protocol.Boxes;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LayerLightEventListener;

/** Свет мира вокруг конструкций: копии тех секций, до которых они достают. */
final class Surroundings {
	/** Столько кадров секция ждёт, не понадобится ли снова. */
	private static final int KEPT = 200;
	/** Больше секций за кадр не копировать: каждая — около 50 мкс. */
	private static final int MOST = 48;

	private static final class Page {
		private int slot;
		private boolean stale = true;
		private int used;
	}

	private final Long2ObjectOpenHashMap<Page> pages = new Long2ObjectOpenHashMap<>();
	private final byte[] bytes = new byte[ShipLight.PAGE];
	private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
	private int frame, left;

	/** В этой секции мира сменился блок или свет. */
	void changed(long section) {
		Page page = pages.get(section);
		if (page != null) {
			page.stale = true;
		}
	}

	/** Новый кадр. */
	void next(LightBuffer buffer) {
		frame++;
		left = MOST;
		pages.values().removeIf(page -> {
			boolean over = frame - page.used > KEPT;
			if (over) {
				buffer.give(page.slot);
			}
			return over;
		});
	}

	/** Где на видеокарте лежит свет этой секции; 0 — его ещё нет. */
	int page(ClientLevel level, LightBuffer buffer, int x, int y, int z) {
		Page page = pages.computeIfAbsent(SectionPos.asLong(x, y, z), key -> new Page());
		page.used = frame;
		if (page.stale && left > 0) {
			LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
			if (chunk == null) {
				return 0; // придёт чанк — секции скажут, что она сменилась
			}
			if (page.slot == 0) {
				page.slot = buffer.take();
			}
			if (page.slot != 0) {
				copy(level, chunk, x, y, z);
				buffer.write(page.slot, bytes);
				page.stale = false;
				left--;
			}
		}
		return page.slot;
	}

	private void copy(ClientLevel level, LevelChunk chunk, int x, int y, int z) {
		copy(level, LightLayer.BLOCK, SectionPos.of(x, y, z), ShipLight.LAMP);
		copy(level, LightLayer.SKY, SectionPos.of(x, y, z), ShipLight.SKY);
		int index = level.getSectionIndexFromSectionY(y);
		LevelChunkSection blocks = index < 0 || index >= chunk.getSectionsCount() ? null : chunk.getSection(index);
		boolean empty = blocks == null || blocks.hasOnlyAir();
		BlockState last = Blocks.AIR.defaultBlockState();
		byte kind = kind(last);
		for (int cell = 0; cell < 4096; cell++) {
			BlockState state = empty ? last : blocks.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
			if (state != last) {
				last = state;
				kind = kind(state);
			}
			bytes[cell * ShipLight.CELL + ShipLight.KIND] = kind;
		}
	}

	/** Лианы не растут снизу, а свисают: в открытую лодку они попадают сверху, и видно их по-настоящему. */
	private static byte kind(BlockState state) {
		if (state.isSolidRender()) {
			return ShipLight.SOLID;
		}
		boolean soft = state.isAir() || BlockTraits.of(Block.getId(state)).shape() == Boxes.EMPTY && !state.is(BlockTags.CLIMBABLE);
		return (byte) ((soft ? ShipLight.SOFT : 0) | (state.getFluidState().isEmpty() ? 0 : ShipLight.FLUID));
	}

	private void copy(ClientLevel level, LightLayer layer, SectionPos section, int what) {
		LayerLightEventListener light = level.getLightEngine().getLayerListener(layer);
		DataLayer data = light.getDataLayerData(section);
		for (int cell = 0; cell < 4096; cell++) {
			int value;
			if (data != null) {
				value = data.get(cell & 15, cell >> 8, cell >> 4 & 15);
			} else if (cell < 256) {
				// данных нет — значит, весь столбец секции светится одинаково
				value = light.getLightValue(at.set(section.minBlockX() + (cell & 15), section.minBlockY(), section.minBlockZ() + (cell >> 4)));
			} else {
				value = (bytes[(cell & 255) * ShipLight.CELL + what] & 255) >> 4;
			}
			bytes[cell * ShipLight.CELL + what] = (byte) (value << 4);
		}
	}

	/** То же, что увидит шейдер в этой точке мира: лампы и небо, 0–240. */
	static void at(ClientLevel level, double x, double y, double z, float[] out) {
		double cornerX = x - 0.5, cornerY = y - 0.5, cornerZ = z - 0.5;
		int lowX = Mth.floor(cornerX), lowY = Mth.floor(cornerY), lowZ = Mth.floor(cornerZ);
		float partX = (float) (cornerX - lowX), partY = (float) (cornerY - lowY), partZ = (float) (cornerZ - lowZ);
		float lamp = 0, sky = 0, all = 0;
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (int i = 0; i < 8; i++) {
			int dx = i & 1, dy = i >> 1 & 1, dz = i >> 2;
			float much = (dx == 0 ? 1 - partX : partX) * (dy == 0 ? 1 - partY : partY) * (dz == 0 ? 1 - partZ : partZ);
			at.set(lowX + dx, lowY + dy, lowZ + dz);
			if (much > 0 && !level.getBlockState(at).isSolidRender()) {
				lamp += much * level.getBrightness(LightLayer.BLOCK, at);
				sky += much * level.getBrightness(LightLayer.SKY, at);
				all += much;
			}
		}
		out[ShipLight.LAMP] = all > 0 ? 16 * lamp / all : 0;
		out[ShipLight.SKY] = all > 0 ? 16 * sky / all : 0;
	}

	void close(LightBuffer buffer) {
		pages.values().forEach(page -> buffer.give(page.slot));
		pages.clear();
	}
}
