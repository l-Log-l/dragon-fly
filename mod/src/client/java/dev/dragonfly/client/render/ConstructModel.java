package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.Ripple;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.light.Shine;
import dev.dragonfly.client.light.ShipShader;
import dev.dragonfly.construct.Frame;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Как выглядит одна конструкция: сетки её секций и поза на этот кадр. */
public final class ConstructModel implements AutoCloseable {
	/** Ближе этого новая секция собирается в том же кадре: иначе блок, который только что поставили, появился бы не сразу. */
	private static final double NEAR = 48 * 48;
	/** Стольким ближним секциям волна раздвигает каждый блок, а по дальним идёт гладкой рябью: там блоков не различить. */
	private static final int MOST_LOOSE = 96;

	final ClientConstruct construct;
	private final Flood flood;
	private final Long2ObjectOpenHashMap<SectionModel> sections = new Long2ObjectOpenHashMap<>();
	/** Секции, которые надо собрать. */
	private final List<SectionModel> dirty = new ArrayList<>();
	/** За кем движутся клетки двора, где волна несёт что-то кроме блоков. */
	private final Long2ObjectOpenHashMap<Leap> leaps = new Long2ObjectOpenHashMap<>();

	// на этот кадр
	Frame frame = Frame.ZERO;
	/** Глаз от нуля конструкции, в её осях, и он же во дворе. */
	Vec3 eye = Vec3.ZERO, yardEye = Vec3.ZERO;
	/** Квадрат расстояния от глаза до её коробки. */
	double distance;
	/** Попадает ли в кадр её свет: он достаёт дальше блоков. */
	boolean shines;
	private @Nullable Frustum frustum;
	/** Её картинка ещё не готова, и на её месте стоит {@link Swap прежняя}, из блоков мира. */
	boolean hidden;
	/** Её блоки уже стали блоками мира, и он вот-вот покажет их сам: вода исчезает вместе с ними, секция за секцией. */
	boolean fading;
	/** Секции с сетками, которые попали в кадр. */
	final List<SectionModel> seen = new ArrayList<>();
	final List<BlockEntityRenderState> blockEntities = new ArrayList<>();
	/** Свет мира вокруг неё и до какого тика он ещё годится. */
	private int ambient;
	private long ambientUntil = Long.MIN_VALUE;

	public ConstructModel(ClientConstruct construct) {
		this.construct = construct;
		flood = new Flood(construct);
	}

	/** Сменились её блоки. */
	public void changed() {
		flood.changed();
	}

	/** Сменился корпус. */
	public void refitted() {
		flood.refitted();
	}

	/** Стоит ли её корпус в лаве или другой непрозрачной жидкости. */
	public boolean molten() {
		return flood.molten();
	}

	Iterable<SectionModel> sections() {
		return sections.values();
	}

	/** В секции двора или рядом с ней что-то сменилось. */
	void dirty(int x, int y, int z, boolean byPlayer) {
		flood.relit();
		long node = SectionPos.asLong(x, y, z);
		SectionModel section = sections.get(node);
		if (section == null) {
			if (!hasBlocks(x, y, z)) {
				return;
			}
			section = new SectionModel(node, construct.zero);
			sections.put(node, section);
		}
		section.urgent |= byPlayer;
		section.version++;
		leaps.clear();
		if (!section.dirty) {
			section.dirty = true;
			dirty.add(section);
		}
	}

	/** В этой секции двора трава должна стать другого цвета. */
	public void repaint(long section) {
		dirty(SectionPos.x(section), SectionPos.y(section), SectionPos.z(section), false);
	}

	private boolean hasBlocks(int x, int y, int z) {
		LevelChunk chunk = construct.chunk(x, z);
		int index = construct.level().getSectionIndexFromSectionY(y);
		return chunk != null && index >= 0 && index < chunk.getSectionsCount() && !chunk.getSection(index).hasOnlyAir();
	}

	/** Новый кадр: где она сейчас и что от неё видно. */
	void look(Vec3 camera, Frustum frustum) {
		frame = construct.frame();
		eye = frame.in(camera.x, camera.y, camera.z);
		yardEye = eye.add(construct.zero.getX(), construct.zero.getY(), construct.zero.getZ());
		distance = construct.box().distanceToSqr(eye);
		this.frustum = frustum;
		gather();
	}

	/** Что от неё попало в кадр. */
	private void gather() {
		seen.clear();
		shines = !hidden && frustum.isVisible(frame.out(construct.box().inflate(Shine.REACH)));
		if (shines && frustum.isVisible(frame.out(construct.box()))) {
			for (SectionModel section : sections.values()) {
				if (section.mesh() != null && sees(section)) {
					seen.add(section);
				}
			}
		}
	}

	/** Прежней картинки больше нет: видна она сама, и уже в этом кадре. */
	void reveal() {
		hidden = false;
		if (frustum != null) {
			gather();
		}
	}

	private boolean sees(Piece piece) {
		return frustum.isVisible(frame.out(new AABB(piece.x(), piece.y(), piece.z(), piece.x() + 16, piece.y() + 16, piece.z() + 16)));
	}

	/**
	 * Всё, что от неё видно в этом кадре. Вода раньше блоков: сквозь стекло борта видна она, а не наоборот.
	 *
	 * @param meshes у кого лежат её сетки
	 * @param ours   рисует ли её наш шейдер: волну знает только он
	 */
	List<Piece> pieces(Meshes meshes, boolean ours) {
		flood.refresh(meshes, distance);
		List<Piece> pieces = new ArrayList<>();
		for (Sheet sheet : flood.sheets()) {
			for (Piece part : sheet.parts()) {
				if (sees(part) && !(fading && gone(part))) {
					pieces.add(part);
				}
			}
		}
		for (SectionModel section : seen) {
			if (section.mesh() != null) {
				section.ride(ours && ripple() != null, ShaderPack.on() || sections.size() > MOST_LOOSE);
				pieces.add(section);
			}
		}
		return pieces;
	}

	/** Всё, от чего на свету будет тень: то же самое, но без перемен — собирать и двигать им будет глаз. */
	List<Piece> shadows() {
		List<Piece> pieces = new ArrayList<>(seen);
		for (Sheet sheet : flood.sheets()) {
			for (Piece part : sheet.parts()) {
				if (sees(part)) {
					pieces.add(part);
				}
			}
		}
		return pieces;
	}

	/** Свет мира вокруг неё, лампы и небо, по байту: им светят той, которой не хватило места среди ближних. Такие далеко, и спешить некуда. */
	int ambient() {
		ClientLevel level = (ClientLevel) construct.level();
		if (level.getGameTime() >= ambientUntil) {
			ambientUntil = level.getGameTime() + 4 + (construct.id & 3);
			ambient = Shine.ambient(level, construct.bounds().getCenter());
		}
		return ambient;
	}

	/** Показывает ли эту секцию уже сам мир. */
	private boolean gone(Piece part) {
		SectionModel section = section(part.x(), part.y(), part.z());
		return section != null && !seen.contains(section);
	}

	/** Секция с этим блоком, считая от нуля конструкции. */
	private @Nullable SectionModel section(int x, int y, int z) {
		return sections.get(SectionPos.asLong(construct.zero.offset(x, y, z)));
	}

	/** Кадр, в котором её ещё не видно. Сетки строятся сами, а свет обычно считают, только когда она на глазах. */
	void prepare() {
		if (construct.whole()) {
			construct.light.refresh();
		}
	}

	/** Готова ли её картинка целиком: и свет, и сетка у каждой секции. */
	boolean prepared() {
		return !construct.dusk && construct.light.known() && !stale() && sections.values().stream().noneMatch(SectionModel::busy) && meshed();
	}

	/**
	 * Есть ли что показать: сетка у каждой секции, пусть и не последняя. По одним устаревшим секциям этого не понять: чанк приходит раньше
	 * своего света, а до тех пор о них здесь не знают.
	 */
	boolean meshed() {
		boolean[] ready = {construct.whole()};
		if (ready[0]) {
			construct.blocks((at, blocks) -> {
				SectionModel section = section(at.minBlockX(), at.minBlockY(), at.minBlockZ());
				ready[0] &= section != null && section.mesh() != null;
			});
		}
		return ready[0];
	}

	boolean stale() {
		return !dirty.isEmpty();
	}

	/** Сколько секций ждёт сборки. */
	int left() {
		return dirty.size();
	}

	/** Собрано ли всё, что сменилось. */
	public boolean fresh() {
		return !stale() && flood.fresh() && sections.values().stream().noneMatch(SectionModel::busy);
	}

	/**
	 * @param newNow собирать ли в этом же кадре новые секции рядом с игроком
	 * @param playerNow и то, что сменил он сам
	 * @param nearNow и всё, что рядом с ним
	 */
	void build(Meshes meshes, boolean newNow, boolean playerNow, boolean nearNow, long deadline) {
		for (int i = 0; i < dirty.size(); i++) {
			SectionModel section = dirty.get(i);
			int x = SectionPos.x(section.node), y = SectionPos.y(section.node), z = SectionPos.z(section.node);
			if (section.gone()) {
				section.dirty = false;
			} else if (!hasBlocks(x, y, z)) {
				section.dirty = false;
				section.close();
				sections.remove(section.node);
				seen.remove(section);
			} else if (!section.busy() && lit(x, z, section.mesh() == null ? 0 : 1)) {
				boolean now = !hidden && distance < NEAR && (section.mesh() == null && newNow || nearNow || playerNow && section.urgent) && System.nanoTime() < deadline;
				if (!now && !meshes.open(deadline)) {
					break;
				}
				section.dirty = section.urgent = false;
				meshes.build(section, yardEye, now);
			}
		}
		dirty.removeIf(section -> !section.dirty);
	}

	// волна

	private @Nullable Ripple ripple() {
		return construct.ripple() != null && ShipShader.waves() ? construct.ripple() : null;
	}

	/**
	 * Пока по ней идёт волна, ближним секциям нужны {@link Loose рыхлые сетки}; когда они есть, волна трогается. Шейдер-пак рисует только то,
	 * что собрал Sodium, и с ним вся она идёт гладкой рябью.
	 */
	void loosen(MeshBuilder builder, double now) {
		Ripple ripple = ripple();
		if (ripple == null || fading) {
			return;
		}
		boolean ready = construct.whole() && dirty.isEmpty(), smooth = ShaderPack.on();
		for (SectionModel section : near()) {
			if (!smooth && section.loosened != section.version && !section.dirty && !section.busy() && builder.ready()) {
				builder.loosen(section, yardEye, yardBox(), () -> construct.ripple() != null);
			}
			ready &= (smooth || section.loosened == section.version) && !section.busy();
		}
		if (hidden) {
			ripple.postpone(now);
		} else {
			ripple.begin(ready, now);
		}
	}

	private Iterable<SectionModel> near() {
		if (sections.size() <= MOST_LOOSE) {
			return sections.values();
		}
		return sections.values().stream().sorted(Comparator.comparingDouble(section -> eye.distanceToSqr(section.x + 8, section.y + 8, section.z + 8))).limit(MOST_LOOSE).toList();
	}

	/** Волна прошла: блоки снова стоят плотно. */
	public void tighten() {
		sections.values().forEach(SectionModel::tighten);
		leaps.clear();
	}

	private AABB yardBox() {
		return construct.box().move(construct.zero);
	}

	/**
	 * Дальше рисуют то, что закреплено в этой клетке двора, — там, куда её отнесла волна.
	 *
	 * @param poses начало осей — нижний угол клетки
	 */
	void ride(PoseStack poses, BlockPos pos, double now) {
		Ripple ripple = construct.ripple();
		SectionModel section = ripple == null ? null : sections.get(SectionPos.asLong(pos));
		if (section != null && section.wave() == Shine.LOOSE) {
			Leap leap = leaps.computeIfAbsent(pos.asLong(), at -> Leap.of(construct.level(), BlockPos.of(at), yardBox()));
			ripple.move(poses, pos.subtract(construct.zero), leap.from().subtract(construct.zero), leap.way(), now);
		} else if (section != null && section.wave() == Shine.SMOOTH) {
			ripple.sway(poses, pos.subtract(construct.zero), now);
		}
	}

	/** Пришёл ли вместе с чанком и его соседями их свет. Соседей может и не быть: они есть только там, куда дошли блоки. */
	private boolean lit(int x, int z, int reach) {
		LevelLightEngine light = construct.level().getLightEngine();
		for (int dx = -reach; dx <= reach; dx++) {
			for (int dz = -reach; dz <= reach; dz++) {
				if (construct.chunk(x + dx, z + dz) != null && !light.lightOnInColumn(SectionPos.getZeroNode(x + dx, z + dz))) {
					return false;
				}
			}
		}
		return true;
	}

	/** Прозрачные грани рисуют от дальних к ближним; когда конструкция поворачивается, порядок меняется. */
	void sort(Meshes meshes) {
		for (SectionModel section : seen) {
			if (!section.busy() && section.mesh() != null && section.mesh().unsorted(yardEye)) {
				meshes.sort(section, yardEye);
			}
		}
	}

	/** Все сетки устарели: сменились настройки или ресурсы. */
	void reset() {
		List<SectionModel> old = List.copyOf(sections.values());
		close();
		for (SectionModel section : old) {
			dirty(SectionPos.x(section.node), SectionPos.y(section.node), SectionPos.z(section.node), false);
		}
	}

	@Override
	public void close() {
		Shine.forget(construct.light);
		flood.close();
		sections.values().forEach(SectionModel::close);
		sections.clear();
		dirty.clear();
		seen.clear();
		blockEntities.clear();
		leaps.clear();
	}
}
