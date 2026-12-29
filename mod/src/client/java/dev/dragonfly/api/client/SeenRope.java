package dev.dragonfly.api.client;

import dev.dragonfly.client.rope.ClientRopes;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/** Верёвка, какой её видит игрок в этом кадре: провисшая, на изгибах — дугой. По ней едут, за неё хватаются, на неё целятся. */
@ApiStatus.NonExtendable
public interface SeenRope {
	/** Все, какие сейчас есть вокруг. */
	static List<SeenRope> all() {
		return ClientRopes.get().seen();
	}

	/** По номеру, который назвал сервер: {@code Rope.thread()}. {@code null} — её здесь не видно. */
	static @Nullable SeenRope get(int thread) {
		return all().stream().filter(rope -> rope.thread() == thread).findFirst().orElse(null);
	}

	int thread();

	/** Где она идёт в мире, от первого конца ко второму, через полблока и чаще. */
	List<Vec3> path();

	/** Подсвечивает её, как ту, что под прицелом. Держится до следующего тика: пока нужно, звать каждый. */
	void highlight();
}
