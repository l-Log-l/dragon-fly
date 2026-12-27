package dev.dragonfly.client.sodium;

import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;

/** Чем Sodium рисует области мира. {@link Pack Пачки} конструкций рисуют тем же. */
public interface Painter {
	/**
	 * Дописывает команды одной секции.
	 *
	 * @param mesh   где у Sodium записано, из чего она состоит
	 * @param faces  какие её стороны рисовать
	 * @param sorted по порядку прозрачных граней, а не подряд
	 */
	void dragonfly$add(MultiDrawBatch batch, long mesh, int faces, boolean sorted);

	/** Рисует всё, что записано. */
	void dragonfly$draw(CommandList commands, RenderRegion.DeviceResources resources, MultiDrawBatch batch, boolean sorted);

	/** Программа, которой сейчас рисуют. */
	ChunkShaderInterface dragonfly$shader();

	/** Какие у него вершины. */
	ChunkVertexType dragonfly$vertices();
}
