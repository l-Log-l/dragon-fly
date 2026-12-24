package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Рыхлая сетка секции: в ней есть и грани между блоками, которых обычно не видно. Она нужна, пока по конструкции идёт волна: блок
 * подпрыгивает, и открываются бока соседей. У каждой вершины записано, за каким блоком она движется и куда, — в старших битах света:
 * самой игре они не нужны.
 */
public final class Loose {
	/** Приписана к куску мира, по которому собирают секцию. */
	public interface Holder {
		void dragonfly$loose(@Nullable Loose loose);
	}

	/** Клеток в ряду, считая по одной от соседних секций: так же их считает {@code wave.glsl}. */
	private static final int WIDE = 18;
	/** Лампа у грани, спрятанной между блоками; у полного блока — первая: её целиком покрывает мёд. Настоящая ярче 240 не бывает. */
	private static final int HIDDEN = 255, PARTLY = 254;
	private static final VertexFormat FORMAT = DefaultVertexFormat.BLOCK;
	private static final int STRIDE = FORMAT.getVertexSize(), LIGHT = FORMAT.getOffset(VertexFormatElement.UV2);

	/** Сколько рыхлых сеток собирают в этот миг. Обычно ни одной, и тогда игре в {@link #NOW} смотреть незачем. */
	private static final AtomicInteger WORKING = new AtomicInteger();
	private static final ThreadLocal<@Nullable Loose> NOW = new ThreadLocal<>();

	private final RenderSectionRegion region;
	private final SectionPos section;
	/** Коробка всей конструкции в координатах двора. */
	private final AABB box;
	/** За кем и куда движется каждая клетка; -1 — ещё не узнавали. */
	private final int[] marks = new int[WIDE * WIDE * WIDE];
	/** Клетка, о которой сборщик спросил последней. */
	private long asked;
	private boolean own;

	Loose(RenderSectionRegion region, SectionPos section, AABB box) {
		this.region = region;
		this.section = section;
		this.box = box;
		Arrays.fill(marks, -1);
	}

	/** Собирает этим сборщиком рыхлую сетку вместо обычной. */
	SectionCompiler.Results compile(Supplier<SectionCompiler.Results> compiler) {
		SectionCompiler.Results results;
		WORKING.incrementAndGet();
		NOW.set(this);
		((Holder) region).dragonfly$loose(this);
		try {
			results = compiler.get();
		} finally {
			((Holder) region).dragonfly$loose(null);
			NOW.remove();
			WORKING.decrementAndGet();
		}
		mark(results);
		return results;
	}

	public void asked(BlockPos pos) {
		if (!own) {
			asked = pos.asLong();
		}
	}

	/** Игра не стала бы рисовать эту грань: сосед с этой стороны, о котором она только что спросила, её закрывает. Не нужна ли она нам? */
	public static boolean wants(Direction side) {
		if (WORKING.get() == 0) {
			return false;
		}
		Loose now = NOW.get();
		return now != null && now.parts(side);
	}

	/** Разойдутся ли эти двое соседей. */
	private boolean parts(Direction side) {
		int one = mark(BlockPos.of(BlockPos.offset(asked, side.getOpposite()))), other = mark(BlockPos.of(asked));
		return one != other && (moves(one) || moves(other));
	}

	private static boolean moves(int mark) {
		return mark / (WIDE * WIDE * WIDE) != Leap.NOWHERE;
	}

	/** За кем и куда движется эта клетка, одним числом. */
	private int mark(BlockPos pos) {
		int place = place(pos);
		if (marks[place] < 0) {
			own = true;
			Leap leap = Leap.of(region, pos, box);
			own = false;
			marks[place] = place(leap.from()) + leap.way() * WIDE * WIDE * WIDE;
		}
		return marks[place];
	}

	/** Номер клетки. Опора бывает и дальше соседней: тогда сойдёт та, что поближе. */
	private int place(BlockPos pos) {
		int x = Math.clamp(pos.getX() - section.minBlockX() + 1, 0, WIDE - 1), y = Math.clamp(pos.getY() - section.minBlockY() + 1, 0, WIDE - 1);
		return (Math.clamp(pos.getZ() - section.minBlockZ() + 1, 0, WIDE - 1) * WIDE + y) * WIDE + x;
	}

	/** Помечает все вершины. */
	private void mark(SectionCompiler.Results results) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
		for (MeshData mesh : results.renderedLayers.values()) {
			ByteBuffer bytes = mesh.vertexBuffer();
			for (int quad = 0; quad < mesh.drawState().vertexCount() / 4; quad++) {
				int first = bytes.position() + quad * 4 * STRIDE;
				Direction side = Flat.cell(bytes, first, section, at);
				int mark = mark(at);
				boolean hidden = flush(bytes, first, side) && !Block.shouldRenderFace(region.getBlockState(at), region.getBlockState(beside.setWithOffset(at, side)), side);
				int lamp = mark % (WIDE * WIDE * WIDE) == place(at) ? HIDDEN : PARTLY;
				for (int vertex = 0; vertex < 4; vertex++) {
					int light = first + vertex * STRIDE + LIGHT;
					bytes.putShort(light, (short) ((hidden ? lamp : bytes.getShort(light) & 255) | (mark & 255) << 8));
					bytes.putShort(light + 2, (short) (bytes.getShort(light + 2) & 255 | mark >> 8 << 8));
				}
			}
		}
	}

	/** Лежит ли эта грань вплотную к соседу. */
	private static boolean flush(ByteBuffer bytes, int first, Direction side) {
		int axis = side.getAxis().ordinal() * 4;
		float at = bytes.getFloat(first + axis);
		return at == Math.rint(at) && at == bytes.getFloat(first + STRIDE + axis) && at == bytes.getFloat(first + 2 * STRIDE + axis);
	}
}
