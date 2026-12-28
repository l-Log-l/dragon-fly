package dev.dragonfly.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.api.Construct;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Что сейчас рисуется и откуда на это смотрят. На конструкции здесь рисуют так, будто она стоит на месте:
 *
 * <pre>{@code
 * ClientConstructEvents.DRAW.register(scene -> {
 * 	for (BlockPos engine : engines) {
 * 		scene.at(engine, here -> here.nodes().submitCustomGeometry(here.poses(), FLAME, Flames::draw));
 * 	}
 * });
 * }</pre>
 *
 * <p>Внутри {@code at} ноль — это место, а оси — той конструкции, на которой оно: она летит и вертится, и нарисованное вместе с ней. Место
 * мира годится тоже, оси тогда обычные. Вести же что-то между кораблями, канат или луч, проще в осях мира: {@link Construct#toWorld} весь
 * кадр говорит, где корабль виден.
 *
 * <p>Здесь только складывают в {@link #nodes} то, что нужно нарисовать, а рисует игра чуть позже: своих команд видеокарте отсюда не дают. Мир
 * можно читать, но не менять. Ни сцену, ни то, что она дала, не хранить.
 */
@ApiStatus.NonExtendable
public interface Scene {
	ClientLevel level();

	/** Какая доля тика прошла: {@code level().getGameTime() + partialTick()} — часы без рывков. */
	float partialTick();

	/** Рисуются тени, а не сама картинка. Надписям и пламени здесь делать нечего. */
	boolean shadow();

	/**
	 * Глаз — в тех же осях, что и всё здесь: внутри {@code at} на конструкции — во дворе, а снаружи — в мире. С ним надпись всегда повёрнута к
	 * игроку, как бы ни лежал корабль.
	 */
	CameraRenderState camera();

	/** Текущее место и поворот. Забудете вернуть, как было, — другим модам это не помешает. */
	PoseStack poses();

	/** Куда складывать, что нарисовать. */
	SubmitNodeCollector nodes();

	/** Попадёт ли эта коробка в кадр: чего не видно, то можно и не рисовать. Коробка — мира или двора. */
	boolean sees(AABB box);

	/** Рисует от угла этого блока, в осях его конструкции или мира. Конструкции не видно — не рисует ничего. */
	default void at(BlockPos block, Consumer<Scene> draw) {
		at(Vec3.atLowerCornerOf(block), draw);
	}

	/** То же, но от любого места, двора или мира. */
	void at(Vec3 place, Consumer<Scene> draw);
}
