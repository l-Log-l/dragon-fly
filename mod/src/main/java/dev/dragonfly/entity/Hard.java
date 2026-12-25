package dev.dragonfly.entity;

import dev.dragonfly.mixin.LevelAccessor;
import java.io.Serializable;
import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.util.AbortableIterationConsumer.Continuation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Те, обо что можно стукнуться: лодки, шалкеры, счастливые гасты.
 *
 * <p>Двигая каждую вещь, игра спрашивает об этом всех её соседей по секции. Из большой ямы их выпадают тысячи, и вопросов выходят миллионы за
 * тик. Поэтому секция помнит своих твёрдых отдельно, а остальных можно и не спрашивать: они всегда отвечают «нет».
 */
public final class Hard {
	/** Секция, которая помнит своих твёрдых. */
	public interface Holder {
		List<Entity> dragonfly$hard();
	}

	/** Вопрос, который существо может переопределить. */
	private interface Question extends BiPredicate<Entity, Entity>, Serializable {
	}

	/** Могут ли о таких стукнуться другие и выбирают ли они сами, обо что стукаться. */
	private static final ClassValue<Boolean> STOPS = answers(Entity::canBeCollidedWith), PICKS = answers(Entity::canCollideWith);

	private Hard() {
	}

	public static boolean is(Entity entity) {
		return STOPS.get(entity.getClass());
	}

	/** Кто из твёрдых задевает коробку. {@code null} — это существо выбирает само, и спрашивать надо каждого. */
	public static @Nullable List<Entity> near(Level level, @Nullable Entity source, AABB box, Predicate<? super Entity> stops) {
		if (source != null && PICKS.get(source.getClass()) || !(((LevelAccessor) level).dragonfly$entities() instanceof LevelEntityGetterAdapter<Entity> all)) {
			return null;
		}
		List<Entity> found = new ArrayList<>(0);
		all.sectionStorage.forEachAccessibleNonEmptySection(box, section -> {
			for (Entity one : ((Holder) section).dragonfly$hard()) {
				if (one != source && one.getBoundingBox().intersects(box) && stops.test(one)) {
					found.add(one);
				}
			}
			return Continuation.CONTINUE;
		});
		return found;
	}

	/** Отвечает ли существо по-своему. Имя метода в собранной игре другое, и знает его только сама ссылка на метод. */
	private static ClassValue<Boolean> answers(Question question) {
		String name;
		try {
			Method inside = question.getClass().getDeclaredMethod("writeReplace");
			inside.setAccessible(true);
			name = ((SerializedLambda) inside.invoke(question)).getImplMethodName();
		} catch (ReflectiveOperationException impossible) {
			throw new AssertionError(impossible);
		}
		return new ClassValue<>() {
			@Override
			protected Boolean computeValue(Class<?> type) {
				try {
					return type.getMethod(name, Entity.class).getDeclaringClass() != Entity.class;
				} catch (NoSuchMethodException impossible) {
					throw new AssertionError(impossible);
				}
			}
		};
	}
}
