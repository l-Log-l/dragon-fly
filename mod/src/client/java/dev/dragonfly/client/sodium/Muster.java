package dev.dragonfly.client.sodium;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.dragonfly.client.render.Piece;
import dev.dragonfly.client.render.SectionModel;
import dev.dragonfly.client.render.Shown;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.caffeinemc.mods.sodium.api.texture.SpriteUtil;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/**
 * Смотр: что из {@link Fleet флота} видно в этом кадре. Где стоит каждая секция, видеокарта узнаёт разом и для всех, поэтому
 * {@link Pack пачка} рисуется одной командой, чьи бы секции в ней ни были и как бы ни повернулись. С шейдер-паком смотров за кадр два:
 * первый — для теней.
 */
final class Muster implements AutoCloseable {
	/** Записей о секции по 16 байт — в том порядке, в каком их читает {@code sodium.vsh}, — и сколько байт занимают все 256. */
	private static final int RECORDS = 4, RECORD = 16, PACK = RenderRegion.REGION_SIZE * RECORDS * RECORD;
	/** На столько пачек буфер рассчитан сразу. */
	private static final int START = 4;
	/** Команд на пачку: каждая сторона каждой секции и ещё одна, в которую Sodium пишет лишнее. */
	private static final int COMMANDS = RenderRegion.REGION_SIZE * ModelQuadFacing.COUNT + 1;

	/** Кого видно из этой пачки; {@code first} — где начинаются её записи. */
	private record Crew(Pack pack, int first, List<Sailor> sailors) {
	}

	private record Sailor(Crew crew, Berth berth, Shown part) {
	}

	/** Смотрит не глаз, а солнце. */
	private final boolean sun;
	/** Сначала те, что ближе. */
	private final Map<Pack, Crew> crews = new LinkedHashMap<>();
	private final MultiDrawBatch batch = new MultiDrawBatch(COMMANDS);
	private @Nullable MappableRingBuffer places;

	Muster(boolean sun) {
		this.sun = sun;
	}

	void clear() {
		crews.clear();
	}

	/** @return {@code false} — у Sodium такой нет */
	boolean show(Shown part) {
		// пока по секции идёт волна, рисуют её рыхлую сетку, но картинки на ней те же
		if (!sun && (part.piece() instanceof SectionModel section ? section.mesh() : part.piece().shown()) instanceof Berth berth) {
			enliven(berth);
		}
		if (!(part.piece().shown() instanceof Berth berth)) {
			return false;
		}
		Crew crew = crews.get(berth.pack());
		if (crew == null) {
			crew = new Crew(berth.pack(), crews.size() * RenderRegion.REGION_SIZE * RECORDS, new ArrayList<>());
			crews.put(berth.pack(), crew);
		}
		crew.sailors.add(new Sailor(crew, berth, part));
		return true;
	}

	/** Sodium умеет оживлять только те картинки, которые видно. */
	private static void enliven(Berth berth) {
		TextureAtlasSprite[] sprites = berth.getAnimatedSprites();
		if (sprites != null) {
			for (TextureAtlasSprite sprite : sprites) {
				SpriteUtil.INSTANCE.markSpriteActive(sprite);
			}
		}
	}

	/** Названы все: места уходят на видеокарту. */
	void send() {
		if (crews.isEmpty()) {
			return;
		}
		int size = crews.size() * PACK;
		if (places == null || places.size() < size) {
			int room = places == null ? START * PACK : places.size();
			while (room < size) {
				room *= 2;
			}
			release();
			places = new MappableRingBuffer(() -> sun ? "Dragon Fly shadows" : "Dragon Fly parts", GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_MAP_WRITE, room);
		} else {
			places.rotate();
		}
		try (GpuBuffer.MappedView view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(places.currentBuffer().slice(0, size), false, true)) {
			for (Crew crew : crews.values()) {
				for (Sailor sailor : crew.sailors) {
					write(sailor.part, view.data(), (crew.first + sailor.berth.getSectionIndex() * RECORDS) * RECORD);
				}
			}
		}
	}

	/**
	 * Место отсчитано от клетки, в которой глаз: рядом с ним дробь у вершины точнее всего, а общие вершины соседних секций попадают в одну и ту
	 * же точку, и щелей между ними не бывает.
	 */
	private static void write(Shown part, ByteBuffer to, int at) {
		Piece piece = part.piece();
		Vec3 eye = part.eye();
		int x = Mth.floor(eye.x), y = Mth.floor(eye.y), z = Mth.floor(eye.z);
		Quaterniondc turn = part.frame().turn();
		to.putFloat(at, (float) turn.x()).putFloat(at + 4, (float) turn.y()).putFloat(at + 8, (float) turn.z()).putFloat(at + 12, (float) turn.w());
		to.putInt(at + 16, piece.x() - x).putInt(at + 20, piece.y() - y).putInt(at + 24, piece.z() - z).putInt(at + 28, part.ship() | piece.wave());
		to.putFloat(at + 32, (float) (eye.x - x)).putFloat(at + 36, (float) (eye.y - y)).putFloat(at + 40, (float) (eye.z - z)).putFloat(at + 44, 0);
		to.putInt(at + 48, piece.x()).putInt(at + 52, piece.y()).putInt(at + 56, piece.z()).putInt(at + 60, part.near());
	}

	/** @param sorted упорядочены ли прозрачные грани */
	void draw(Painter painter, ChunkRenderMatrices matrices, CommandList commands, TerrainRenderPass pass, boolean sorted) {
		if (crews.isEmpty() || places == null) {
			return;
		}
		boolean whole = SodiumLight.ships(places.currentBuffer());
		if (!pass.isTranslucent()) {
			for (Crew crew : crews.values()) {
				draw(painter, matrices, commands, pass, sorted, whole, crew, crew.sailors);
			}
			return;
		}
		// от дальних к ближним, а вода раньше стекла той же секции: так они и названы
		List<Sailor> all = new ArrayList<>();
		for (Crew crew : crews.values()) {
			SectionRenderDataStorage storage = crew.pack.getStorage(pass);
			for (Sailor sailor : crew.sailors) {
				if (storage != null && SectionRenderDataUnsafe.getSliceMask(storage.getDataPointer(sailor.berth.getSectionIndex())) != 0) {
					all.add(sailor);
				}
			}
		}
		all.sort(Comparator.comparingDouble(sailor -> -sailor.part.distance()));
		for (int from = 0, to = 0; from < all.size(); from = to) {
			Crew crew = all.get(from).crew;
			while (to < all.size() && all.get(to).crew == crew) {
				to++;
			}
			draw(painter, matrices, commands, pass, sorted, whole, crew, all.subList(from, to));
		}
	}

	/**
	 * Рисует этих из одной пачки.
	 *
	 * @param whole знает ли шейдер места секций. Наш мог и не собраться, а чужой их не знает, и каждую ставит своя матрица
	 */
	private void draw(Painter painter, ChunkRenderMatrices matrices, CommandList commands, TerrainRenderPass pass, boolean sorted, boolean whole, Crew crew, List<Sailor> sailors) {
		SectionRenderDataStorage storage = crew.pack.getStorage(pass);
		RenderRegion.DeviceResources resources = crew.pack.getResources();
		if (storage == null || resources == null) {
			return;
		}
		ChunkShaderInterface shader = painter.dragonfly$shader();
		shader.setChunkData(resources.prepareChunkData(commands), 0);
		if (whole) {
			SodiumLight.crew(crew.first);
			shader.setRegionOffset(0, 0, 0);
		}
		batch.clear();
		for (Sailor sailor : sailors) {
			long mesh = storage.getDataPointer(sailor.berth.getSectionIndex());
			int faces = faces(sailor.part) & SectionRenderDataUnsafe.getSliceMask(mesh);
			if (faces == 0) {
				continue;
			}
			painter.dragonfly$add(batch, mesh, faces, sorted);
			if (!whole) {
				place(shader, matrices, sailor);
				painter.dragonfly$draw(commands, resources, batch, sorted);
				batch.clear();
			}
		}
		if (!batch.isEmpty()) {
			painter.dragonfly$draw(commands, resources, batch, sorted);
		}
		if (!whole) {
			shader.setModelViewMatrix(matrices.modelView());
		}
	}

	/** Какие стороны секции видны из того места, где глаз. Солнцу нужны все: тень бросают и те, что от него отвёрнуты. */
	private int faces(Shown part) {
		if (sun || !SodiumClientMod.options().performance.useBlockFaceCulling) {
			return ModelQuadFacing.ALL;
		}
		Vec3 eye = part.eye();
		Piece piece = part.piece();
		return DefaultChunkRenderer.getVisibleFaces(Mth.floor(eye.x), Mth.floor(eye.y), Mth.floor(eye.z), piece.x() >> 4, piece.y() >> 4, piece.z() >> 4);
	}

	/** Место секции в области Sodium прибавит сам, по её номеру. */
	private static void place(ChunkShaderInterface shader, ChunkRenderMatrices matrices, Sailor sailor) {
		Vec3 eye = sailor.part.eye();
		Piece piece = sailor.part.piece();
		int index = sailor.berth.getSectionIndex();
		shader.setModelViewMatrix(new Matrix4f(matrices.modelView()).rotate(new Quaternionf(sailor.part.frame().turn())));
		shader.setRegionOffset((float) (piece.x() - 16 * LocalSectionIndex.unpackX(index) - eye.x), (float) (piece.y() - 16 * LocalSectionIndex.unpackY(index) - eye.y),
				(float) (piece.z() - 16 * LocalSectionIndex.unpackZ(index) - eye.z));
	}

	private void release() {
		if (places != null) {
			places.close();
			places = null;
		}
	}

	@Override
	public void close() {
		clear();
		batch.delete();
		release();
	}
}
