package dev.dragonfly.client.light;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.dragonfly.Tuning;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.client.Ripple;
import dev.dragonfly.client.render.Piece;
import dev.dragonfly.client.render.Shown;
import dev.dragonfly.client.render.Terrain;
import dev.dragonfly.construct.Frame;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicUniformStorage;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL20C;

/**
 * Один свет на всех: мир освещает конструкции, их лампы — мир и друг друга, а под ними лежит тень. Свет, как и у игры, считается в
 * вершинах, но по объёмам на видеокарте: корабль едет, а сетки прежние.
 */
public final class Shine implements AutoCloseable {
	/** Сколько конструкций помещается в кадр и сколько из них может быть рядом с одной секцией: как в {@code ships.glsl}. */
	private static final int MOST = 64, NEAR = 4;
	/** Как далеко от блоков конструкции достаёт её свет. */
	public static final double REACH = ShipLight.REACH;
	/** Имя блока, в котором шейдер находит секцию, и место той, рядом с которой конструкций нет. */
	public static final String SECTION = "DragonflySection";
	public static final int NOTHING = 0;
	private static final int HEAD = 32, SHIP = 160;
	/**
	 * Как волна движет секцию: каждый блок сам по себе, по меткам {@link dev.dragonfly.client.render.Loose рыхлой сетки}, или гладкой рябью
	 * по всей секции разом. Дописывается к номеру конструкции.
	 */
	public static final int LOOSE = 256, SMOOTH = 512;
	/** Этим склеены блоки, и в швах это видно. */
	private static final Identifier HONEY = Identifier.withDefaultNamespace("block/honey_block_side");
	/** Дальше этого свет мира у конструкции один на всю её. */
	private static final double FAR = 160;
	/** Больше секций мира вокруг одной конструкции не бывает. */
	private static final int WIDE = 4096;
	/** Столько секций мира Sodium рисует за раз: 8×4×8. */
	private static final int REGION = 256;

	/** Что нужно знать шейдеру о секции. */
	private record Place(int x, int y, int z, int owner, int near) implements DynamicUniformStorage.DynamicUniform {
		@Override
		public void write(ByteBuffer to) {
			Std140Builder.intoBuffer(to).putIVec4(x, y, z, owner).putIVec4(near & 255, near >> 8 & 255, near >> 16 & 255, near >>> 24);
		}
	}

	/** Конструкция в этом кадре. */
	private record Ship(ClientConstruct construct, Frame frame, AABB reach) {
	}

	private static @Nullable Shine instance;

	private final LightBuffer buffer = new LightBuffer();
	private final Surroundings surroundings = new Surroundings();
	private final MappableRingBuffer fleet = new MappableRingBuffer(() -> "Dragon Fly ships", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, HEAD + MOST * SHIP);
	private final DynamicUniformStorage<Place> storage = new DynamicUniformStorage<>("Dragon Fly sections", 32, 256);

	// этот кадр
	private final List<Ship> ships = new ArrayList<>();
	/** Секции мира, до которых достаёт свет конструкций: до четырёх их номеров, по байту на каждый. */
	private final Long2IntOpenHashMap near = new Long2IntOpenHashMap();
	/** Области мира, которые рисует Sodium, если рядом есть конструкции, и таблицы: какие — у каждой секции. Сначала ближние. */
	private final Long2IntLinkedOpenHashMap regions = new Long2IntLinkedOpenHashMap();
	private final List<Place> places = new ArrayList<>();
	private int baseX, baseY, baseZ;
	private boolean molten, waving;
	private @Nullable GpuBuffer shown;

	public static Shine get() {
		if (instance == null) {
			instance = new Shine();
		}
		return instance;
	}

	/** В этой секции мира сменился блок или свет. */
	public static void changed(int x, int y, int z) {
		if (instance != null) {
			instance.surroundings.changed(SectionPos.asLong(x, y, z));
		}
	}

	/** Игрок ушёл из этого мира. */
	public static void leave() {
		if (instance != null) {
			instance.surroundings.close(instance.buffer);
			instance.clear();
		}
	}

	/** Конструкции больше нет. */
	public static void forget(OwnLight light) {
		if (instance != null) {
			light.release(instance.buffer);
		}
	}

	/** В этом кадре конструкций нет. */
	public static void rest() {
		if (instance != null) {
			instance.clear();
		}
	}

	/** Есть ли они в этом кадре. */
	public static boolean glows() {
		return instance != null && !instance.ships.isEmpty();
	}

	private void clear() {
		ships.clear();
		near.clear();
		regions.clear();
		places.clear();
		molten = waving = false;
	}

	/** Свет мира в этой точке: лампы и небо, по байту. */
	public static int ambient(ClientLevel level, Vec3 at) {
		float[] light = new float[3];
		Surroundings.at(level, at.x, at.y, at.z, light);
		return Math.round(light[ShipLight.LAMP]) | Math.round(light[ShipLight.SKY]) << 8;
	}

	/** Начинает кадр. {@code false} — видеокарта так не умеет или игрок так не хочет: рисовать по-старому. */
	public boolean start(Vec3 camera) {
		clear();
		if (!Tuning.SHIP_LIGHT.get() || !buffer.works() || !Terrain.SODIUM && !ShipShader.works()) {
			return false;
		}
		surroundings.next(buffer);
		places.add(new Place(0, 0, 0, 0, 0));
		baseX = Mth.floor(camera.x) & ~15;
		baseY = Mth.floor(camera.y) & ~15;
		baseZ = Mth.floor(camera.z) & ~15;
		return true;
	}

	/**
	 * Добавляет конструкцию: сначала ближние.
	 *
	 * @return её номер в этом кадре, с единицы; 0 — не поместилась
	 */
	public int add(ClientConstruct construct) {
		if (ships.size() == MOST) {
			return 0;
		}
		Frame frame = construct.frame();
		AABB reach = frame.out(construct.box().inflate(ShipLight.REACH));
		ships.add(new Ship(construct, frame, reach));
		molten |= construct.model.molten();
		int number = ships.size();
		for (int x = Mth.floor(reach.minX) >> 4; x <= Mth.floor(reach.maxX) >> 4; x++) {
			for (int y = Mth.floor(reach.minY) >> 4; y <= Mth.floor(reach.maxY) >> 4; y++) {
				for (int z = Mth.floor(reach.minZ) >> 4; z <= Mth.floor(reach.maxZ) >> 4; z++) {
					long section = SectionPos.asLong(x, y, z);
					near.put(section, join(near.get(section), number));
					regions.putIfAbsent(SectionPos.asLong(x >> 3, y >> 2, z >> 3), -1);
				}
			}
		}
		return number;
	}

	/** Дописывает номер, если место ещё есть: ближние уже записаны. */
	private static int join(int near, int number) {
		for (int i = 0; i < NEAR; i++) {
			if ((near >>> i * 8 & 255) == 0) {
				return near | number << i * 8;
			}
		}
		return near;
	}

	/** Стоит ли чей-нибудь корпус в лаве или другой непрозрачной жидкости. */
	public boolean molten() {
		return molten;
	}

	/** Движет ли волна хоть одну секцию этого кадра. */
	boolean waving() {
		return waving;
	}

	/** Есть ли рядом с этой секцией мира конструкции. */
	public boolean reaches(long section) {
		return near.get(section) != 0;
	}

	/** Записывает секцию мира. Возвращает её номер среди записанных. */
	public int world(long section) {
		places.add(new Place((SectionPos.x(section) << 4) - baseX, (SectionPos.y(section) << 4) - baseY, (SectionPos.z(section) << 4) - baseZ, 0, near.get(section)));
		return places.size() - 1;
	}

	/** Чей ещё свет достаёт до этой части конструкции с этим номером: до четырёх номеров, по байту на каждый. */
	public int near(int number, Piece piece) {
		int x = piece.x(), y = piece.y(), z = piece.z();
		AABB box = ships.get(number - 1).frame.out(new AABB(x, y, z, x + 16, y + 16, z + 16));
		int others = 0;
		for (int i = 0; i < ships.size(); i++) {
			if (i != number - 1 && ships.get(i).reach.intersects(box)) {
				others = join(others, i + 1);
			}
		}
		return others;
	}

	/** Записывает часть конструкции. */
	public int own(Shown part) {
		Piece piece = part.piece();
		waving |= piece.wave() != 0;
		places.add(new Place(piece.x(), piece.y(), piece.z(), part.ship() | piece.wave(), part.near()));
		return places.size() - 1;
	}

	/** Отправляет всё на видеокарту. Возвращает записанные секции по порядку. */
	public GpuBufferSlice[] send(ClientLevel level) {
		fleet.rotate();
		storage.endFrame();
		try (GpuBuffer.MappedView view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(fleet.currentBuffer(), false, true)) {
			Std140Builder to = Std140Builder.intoBuffer(view.data());
			to.putVec4(level.getShade(Direction.EAST, true), level.getShade(Direction.UP, true), level.getShade(Direction.SOUTH, true), level.getShade(Direction.DOWN, true));
			TextureAtlasSprite honey = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(HONEY);
			to.putVec4(honey.getU0(), honey.getV0(), honey.getU1(), honey.getV1());
			for (Ship ship : ships) {
				write(level, ship, to);
			}
		}
		if (Terrain.SODIUM) {
			writeRegions();
		}
		shown = buffer.show();
		return storage.writeUniforms(places.toArray(Place[]::new));
	}

	/** Секции в таблице стоят в том же порядке, в каком их считает Sodium. */
	private void writeRegions() {
		for (Long2IntMap.Entry region : regions.long2IntEntrySet()) {
			region.setValue(buffer.blank(REGION));
		}
		for (Long2IntMap.Entry one : near.long2IntEntrySet()) {
			int x = SectionPos.x(one.getLongKey()), y = SectionPos.y(one.getLongKey()), z = SectionPos.z(one.getLongKey());
			int table = regions.get(SectionPos.asLong(x >> 3, y >> 2, z >> 3));
			if (table >= 0) {
				buffer.entry(table + ((x & 7) << 5 | (z & 7) << 2 | y & 3), one.getIntValue());
			}
		}
	}

	private void write(ClientLevel level, Ship ship, Std140Builder to) {
		OwnLight own = ship.construct.light;
		own.refresh();
		ShipLight light = own.get();
		int[] slots = own.store(buffer);
		int table = light == null ? -1 : buffer.table(slots.length);
		for (int i = 0; table >= 0 && i < slots.length; i++) {
			buffer.entry(table + i, slots[i]);
		}

		AABB box = ship.construct.box();
		Frame frame = ship.frame;
		Quaterniondc turn = frame.turn();
		Vec3 middle = box.getCenter(), at = frame.out(middle.x, middle.y, middle.z);
		float[] ambient = new float[3];
		Surroundings.at(level, at.x, at.y, at.z, ambient);

		to.putVec4((float) turn.x(), (float) turn.y(), (float) turn.z(), (float) turn.w());
		to.putVec4((float) (frame.x - baseX), (float) (frame.y - baseY), (float) (frame.z - baseZ), light == null || light.upright ? 1 : 0);
		to.putVec4((float) box.minX, (float) box.minY, (float) box.minZ, ambient[ShipLight.LAMP] / 255);
		to.putVec4((float) box.maxX, (float) box.maxY, (float) box.maxZ, ambient[ShipLight.SKY] / 255);
		if (table < 0) {
			to.putIVec4(0, 0, 0, 0).putIVec4(0, 0, 0, 0);
		} else {
			to.putIVec4(light.lowX, light.lowY, light.lowZ, table).putIVec4(light.sizeX, light.sizeY, light.sizeZ, 0);
		}
		around(level, frame.out(box).inflate(1.01), at.distanceToSqr(baseX, baseY, baseZ), to);
		Ripple ripple = ship.construct.ripple();
		if (ripple == null) {
			to.putVec4(0, 0, 0, 0).putVec4(1, 1, 0, 0);
		} else {
			to.putVec4((float) ripple.heart.x, (float) ripple.heart.y, (float) ripple.heart.z, (float) ripple.time(ClientConstructs.of(level).now()));
			to.putVec4(ripple.wave.reach(), (float) ripple.wave.spread(), ripple.wave.landing() ? 1 : 0, ripple.wave.glued() ? 1 : 0);
		}
	}

	/** Таблица света мира вокруг этой коробки. */
	private void around(ClientLevel level, AABB bounds, double distance, Std140Builder to) {
		int lowX = Mth.floor(bounds.minX) >> 4, lowY = Mth.floor(bounds.minY) >> 4, lowZ = Mth.floor(bounds.minZ) >> 4;
		int sizeX = (Mth.floor(bounds.maxX) >> 4) - lowX + 1, sizeY = (Mth.floor(bounds.maxY) >> 4) - lowY + 1, sizeZ = (Mth.floor(bounds.maxZ) >> 4) - lowZ + 1;
		int table = distance > FAR * FAR || (long) sizeX * sizeY * sizeZ > WIDE ? -1 : buffer.table(sizeX * sizeY * sizeZ);
		if (table < 0) {
			to.putIVec4(0, 0, 0, 0).putIVec4(0, 0, 0, 0);
			return;
		}
		to.putIVec4(lowX - (baseX >> 4), lowY - (baseY >> 4), lowZ - (baseZ >> 4), table).putIVec4(sizeX, sizeY, sizeZ, 0);
		for (int y = 0; y < sizeY; y++) {
			for (int z = 0; z < sizeZ; z++) {
				for (int x = 0; x < sizeX; x++) {
					buffer.entry(table++, surroundings.page(level, buffer, lowX + x, lowY + y, lowZ + z));
				}
			}
		}
	}

	/** Говорит программе Sodium, какую область она сейчас рисует: где угол от угла секции, в которой глаз, и где таблица конструкций рядом. */
	public void region(int uniform, int x, int y, int z) {
		GL20C.glUniform4i(uniform, x - baseX, y - baseY, z - baseZ, regions.getOrDefault(SectionPos.asLong(x >> 7, y >> 6, z >> 7), -1));
	}

	/** Все конструкции кадра. */
	public GpuBuffer fleet() {
		return fleet.currentBuffer();
	}

	/** Их свет, свет мира вокруг них и все таблицы. */
	public GpuBuffer light() {
		return shown;
	}

	/** Готовит проход: дальше рисуют конвейерами {@link ShipShader}. */
	public void bind(RenderPass pass) {
		pass.setUniform(ShipShader.SHIPS, fleet.currentBuffer());
		pass.setUniform(ShipShader.LIGHT, shown);
	}

	@Override
	public void close() {
		buffer.close();
		fleet.close();
		storage.close();
	}
}
