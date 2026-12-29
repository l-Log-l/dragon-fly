package dev.dragonfly.api.device;

import dev.dragonfly.device.Plate;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Пластина, которую держит поток: крыло, парус, парашют, киль, подводное крыло. Подъёмную силу и сопротивление находит движок — по скорости, углу к
 * потоку и по тому, в воздухе она сейчас или в воде.
 *
 * <pre>{@code
 * Wing.across(Direction.UP).area(25).aspect(6)      // крыло: длинное и узкое
 * Wing.across(facing).area(40)                      // парус
 * Wing.across(Direction.EAST).area(10).rudder(25)   // руль, которым правит штурвал
 * }</pre>
 *
 * <p>Воздух здесь настоящий, а корабли — из цельных брёвен. Квадратный блок² крыла на двадцати блоках в секунду держит килограммов двадцать пять, а блок
 * досок весит семьсот. Чтобы такое летало, площадь берут с запасом, раз в двадцать–тридцать больше, чем на вид.
 */
@ApiStatus.NonExtendable
public interface Wing extends Device {
	/** Поток давит на неё с этой стороны и с противоположной: {@code UP} — лежит, как крыло, {@code NORTH} — стоит, как парус. */
	static Wing across(Direction normal) {
		return Plate.across(normal.getUnitVec3());
	}

	/** То же наискось. Длина стрелки не важна. */
	static Wing across(Vec3 normal) {
		return Plate.across(normal);
	}

	/** Площадь, блоков². Сначала — один. */
	Wing area(double blocks);

	/** Удлинение: во сколько раз размах больше ширины. Чем оно больше, тем лучше крыло держит под малым углом. Сначала — 1, как у паруса. */
	Wing aspect(double ratio);

	/** Поток давит не в середину блока, а в это место, от его нижнего угла. */
	Wing at(double x, double y, double z);

	/** Поворачивается: {@link Helm штурвал} вправе наклонить её к потоку на столько градусов в обе стороны. Больше 34 не бывает: поток сорвётся. */
	Wing rudder(double degrees);
}
