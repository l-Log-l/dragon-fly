package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;

// Файл создан по crates/bridge/src/protocol.rs командой `cargo run -p bridge --bin java`. Руками не править.

/** Приказы миру: движок исполнит их по порядку. */
public final class Orders extends Messages {

	/**
	 * Что движок знает о состоянии блока. Приходит раньше первой секции с ним.
	 *
	 * @param state Номер в {@code Block.BLOCK_STATE_REGISTRY}.
	 * @param friction Трение; у пары блоков — меньшее из двух.
	 * @param bounce Доля скорости, которую возвращает удар; у пары — большая.
	 * @param stick Сколько держит липкая грань, кПа; у пары — большее. 0 — не липнет, меньше нуля — и к нему не липнет ничего.
	 * @param strength кДж, которые поглощает блок, разрушаясь.
	 * @param mass кг
	 * @param fluid Вид жидкости, 0 — нет.
	 * @param amount {@code FluidState.getAmount}.
	 * @param falling {@code FlowingFluid.FALLING}.
	 * @param solid {@code BlockState.blocksMotion}.
	 * @param tight Жидкость сюда не заходит, хотя форма пропустила бы.
	 * @param binds Соседние блоки держатся за него, хотя формы у него сейчас нет: открытая калитка.
	 */
	public void state(int state, Boxes boxes, float friction, float bounce, float stick, float strength, float mass, int fluid, int amount, boolean falling, boolean solid, boolean tight, boolean binds) {
		ByteBuffer bytes = begin(1, 30 + boxes.size());
		bytes.putInt(state);
		boxes.write(bytes);
		bytes.putFloat(friction);
		bytes.putFloat(bounce);
		bytes.putFloat(stick);
		bytes.putFloat(strength);
		bytes.putFloat(mass);
		bytes.put((byte) fluid);
		bytes.put((byte) amount);
		bytes.put((byte) (falling ? 1 : 0));
		bytes.put((byte) (solid ? 1 : 0));
		bytes.put((byte) (tight ? 1 : 0));
		bytes.put((byte) (binds ? 1 : 0));
	}

	/**
	 * Жидкость номер {@code kind}.
	 *
	 * @param density кг в блоке
	 * @param drag Во сколько раз тормозит сильнее обычной жидкости той же плотности.
	 * @param flow Скорость течения, блоков/с.
	 * @param calm Медленнее этого тормозит как вязкая, блоков/с.
	 */
	public void liquid(int kind, float density, float drag, float flow, float calm) {
		ByteBuffer bytes = begin(2, 17);
		bytes.put((byte) kind);
		bytes.putFloat(density);
		bytes.putFloat(drag);
		bytes.putFloat(flow);
		bytes.putFloat(calm);
	}

	/**
	 * Воздух измерения.
	 *
	 * @param density кг в блоке на высоте {@code sea}; 0 — воздуха нет.
	 * @param thinning Доля плотности, теряемая на блок высоты.
	 * @param windX Блоков в секунду.
	 */
	public void air(float density, float drag, float sea, float thinning, float windX, float windY, float windZ) {
		ByteBuffer bytes = begin(3, 28);
		bytes.putFloat(density);
		bytes.putFloat(drag);
		bytes.putFloat(sea);
		bytes.putFloat(thinning);
		bytes.putFloat(windX);
		bytes.putFloat(windY);
		bytes.putFloat(windZ);
	}

	/** Тяготение, блоков/с². */
	public void gravity(float value) {
		ByteBuffer bytes = begin(4, 4);
		bytes.putFloat(value);
	}

	/** Таблица блоков сменилась посреди игры: пересчитать все секции. Секции с особыми массами прислать следом. */
	public void refresh() {
		begin(5, 0);
	}

	/** Ломаются ли блоки от ударов. */
	public void breaks(boolean on) {
		ByteBuffer bytes = begin(6, 1);
		bytes.put((byte) (on ? 1 : 0));
	}

	/**
	 * Какие блоки секции удар не ломает: земля под чужой защитой. Прежний ответ о ней забывается, а вместе с секцией рельефа или с телом — и этот.
	 *
	 * @param body Чья секция; 0 — рельефа.
	 */
	public void spare(long body, int atX, int atY, int atZ, Mask cells) {
		ByteBuffer bytes = begin(7, 20 + cells.size());
		bytes.putLong(body);
		bytes.putInt(atX);
		bytes.putInt(atY);
		bytes.putInt(atZ);
		cells.write(bytes);
	}

	/**
	 * Стена вокруг мира: наружу тел не выпускает, а внутрь впускает.
	 *
	 * @param number 0 — граница, поставленная в игре, 1 — последний край.
	 * @param lowX Границы блоков. Наименьшее число снизу и наибольшее сверху — стены с этой стороны нет.
	 */
	public void border(int number, int lowX, int lowY, int lowZ, int highX, int highY, int highZ) {
		ByteBuffer bytes = begin(8, 25);
		bytes.put((byte) number);
		bytes.putInt(lowX);
		bytes.putInt(lowY);
		bytes.putInt(lowZ);
		bytes.putInt(highX);
		bytes.putInt(highY);
		bytes.putInt(highZ);
	}

	/** Сколько потоков считают; 0 — пусть решает движок. Ответ от этого не зависит, только скорость. */
	public void threads(int count) {
		ByteBuffer bytes = begin(9, 4);
		bytes.putInt(count);
	}

	/**
	 * Секция рельефа.
	 *
	 * @param atX Номер секции, {@code SectionPos}.
	 */
	public void terrain(int atX, int atY, int atZ, States states, CellShapes placed) {
		ByteBuffer bytes = begin(10, 12 + states.size() + placed.size());
		bytes.putInt(atX);
		bytes.putInt(atY);
		bytes.putInt(atZ);
		states.write(bytes);
		placed.write(bytes);
	}

	/** Секции рельефа больше нет: чанк выгружен. */
	public void forget(int atX, int atY, int atZ) {
		ByteBuffer bytes = begin(11, 12);
		bytes.putInt(atX);
		bytes.putInt(atY);
		bytes.putInt(atZ);
	}

	/**
	 * Новое тело. Номер выдаёт Java: поколение в старших 32 битах, место в младших.
	 *
	 * @param free Двигают ли его силы; иначе только игра.
	 * @param pose Где в мире его нулевой угол.
	 */
	public void body(long body, boolean free, Pose pose) {
		ByteBuffer bytes = begin(20, 49);
		bytes.putLong(body);
		bytes.put((byte) (free ? 1 : 0));
		pose.write(bytes);
	}

	public void remove(long body) {
		ByteBuffer bytes = begin(21, 8);
		bytes.putLong(body);
	}

	/** Секция тела; {@code at} — её номер от нуля тела. Пустая секция просто исчезает. */
	public void section(long body, int atX, int atY, int atZ, States states, CellShapes placed, CellMasses masses) {
		ByteBuffer bytes = begin(22, 20 + states.size() + placed.size() + masses.size());
		bytes.putLong(body);
		bytes.putInt(atX);
		bytes.putInt(atY);
		bytes.putInt(atZ);
		states.write(bytes);
		placed.write(bytes);
		masses.write(bytes);
	}

	/** Поставить тело в другое место. Пути между местами нет, стоящие на нём не едут. */
	public void place(long body, Pose pose) {
		ByteBuffer bytes = begin(23, 48);
		bytes.putLong(body);
		pose.write(bytes);
	}

	/** Перевести тело в новую позу за тик: стоящие на нём едут, стены толкают. */
	public void move(long body, Pose pose) {
		ByteBuffer bytes = begin(24, 48);
		bytes.putLong(body);
		pose.write(bytes);
	}

	/** Задать скорости: блоков/с и радиан/с. */
	public void motion(long body, float velocityX, float velocityY, float velocityZ, float spinX, float spinY, float spinZ) {
		ByteBuffer bytes = begin(25, 32);
		bytes.putLong(body);
		bytes.putFloat(velocityX);
		bytes.putFloat(velocityY);
		bytes.putFloat(velocityZ);
		bytes.putFloat(spinX);
		bytes.putFloat(spinY);
		bytes.putFloat(spinZ);
	}

	/** Сменить, кто двигает тело. */
	public void free(long body, boolean free) {
		ByteBuffer bytes = begin(26, 9);
		bytes.putLong(body);
		bytes.put((byte) (free ? 1 : 0));
	}

	/** Удар: импульс, кг·блок/с, в точке мира. */
	public void strike(long body, float impulseX, float impulseY, float impulseZ, long pointX, long pointY, long pointZ) {
		ByteBuffer bytes = begin(27, 44);
		bytes.putLong(body);
		bytes.putFloat(impulseX);
		bytes.putFloat(impulseY);
		bytes.putFloat(impulseZ);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
	}

	/** Сила, Н, в точке мира на весь ближайший тик. */
	public void push(long body, float forceX, float forceY, float forceZ, long pointX, long pointY, long pointZ) {
		ByteBuffer bytes = begin(28, 44);
		bytes.putLong(body);
		bytes.putFloat(forceX);
		bytes.putFloat(forceY);
		bytes.putFloat(forceZ);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
	}

	/** Момент, Н·м, на весь ближайший тик. */
	public void twist(long body, float torqueX, float torqueY, float torqueZ) {
		ByteBuffer bytes = begin(29, 20);
		bytes.putLong(body);
		bytes.putFloat(torqueX);
		bytes.putFloat(torqueY);
		bytes.putFloat(torqueZ);
	}

	/** Множитель тяготения тела. */
	public void weight(long body, float gravity) {
		ByteBuffer bytes = begin(30, 12);
		bytes.putLong(body);
		bytes.putFloat(gravity);
	}

	/** Прибавить {@code water} блоков жидкости в отсек, где лежит клетка тела; меньше нуля — убавить. Чужая жидкость не нальётся. */
	public void pour(long body, int cellX, int cellY, int cellZ, int kind, float water) {
		ByteBuffer bytes = begin(31, 25);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) kind);
		bytes.putFloat(water);
	}

	/** Существо массой {@code mass} кг шло со скоростью {@code velocity} и остановилось о блок с нормалью {@code normal}. */
	public void tread(long body, long pointX, long pointY, long pointZ, float normalX, float normalY, float normalZ, float velocityX, float velocityY, float velocityZ, float mass) {
		ByteBuffer bytes = begin(32, 60);
		bytes.putLong(body);
		bytes.putLong(pointX);
		bytes.putLong(pointY);
		bytes.putLong(pointZ);
		bytes.putFloat(normalX);
		bytes.putFloat(normalY);
		bytes.putFloat(normalZ);
		bytes.putFloat(velocityX);
		bytes.putFloat(velocityY);
		bytes.putFloat(velocityZ);
		bytes.putFloat(mass);
	}

	/** Остановить тело или отпустить. Остановленное стоит, где стоит, а скорость помнит. */
	public void hold(long body, boolean held) {
		ByteBuffer bytes = begin(33, 9);
		bytes.putLong(body);
		bytes.put((byte) (held ? 1 : 0));
	}

	/** Тело — кусок, отвалившийся от {@code from}: каждый его блок летит дальше, как летел. Давать после его секций. */
	public void inherit(long body, long from) {
		ByteBuffer bytes = begin(34, 16);
		bytes.putLong(body);
		bytes.putLong(from);
	}

	/** Проверить, не распалось ли тело, даже если блоков из него не вынимали. */
	public void doubt(long body) {
		ByteBuffer bytes = begin(35, 8);
		bytes.putLong(body);
	}

	/** Эти клетки секции тела сухие, хотя стена отсека уже пробита: вода туда ещё не дошла, когда мир сохранили. Давать сразу после секций нового тела. */
	public void dry(long body, int atX, int atY, int atZ, Mask cells) {
		ByteBuffer bytes = begin(36, 20 + cells.size());
		bytes.putLong(body);
		bytes.putInt(atX);
		bytes.putInt(atY);
		bytes.putInt(atZ);
		cells.write(bytes);
	}

	/** Беречь: пока так, удары не ломают ни это тело, ни то, во что оно упёрлось. */
	public void gentle(long body, boolean on) {
		ByteBuffer bytes = begin(37, 9);
		bytes.putLong(body);
		bytes.put((byte) (on ? 1 : 0));
	}

	/**
	 * Новое существо или его часть, а если такое уже есть — другая форма для него. Куда ему идти, велит {@code Lead}.
	 *
	 * @param boxes Коробки его формы от нуля тела.
	 * @param mass кг
	 */
	public void being(long body, Boxes boxes, float mass) {
		ByteBuffer bytes = begin(38, 12 + boxes.size());
		bytes.putLong(body);
		boxes.write(bytes);
		bytes.putFloat(mass);
	}

	/**
	 * Ведёт существо. Так оно и живёт каждый тик, пока не поведут иначе.
	 *
	 * @param pose Где сейчас его ноль.
	 * @param wayX С какой скоростью этот ноль идёт, блоков/с, и как существо поворачивается, рад/с.
	 * @param lowX С какими силами оно может держаться, Н, по осям мира: наименьшие, не больше нуля, и наибольшие.
	 * @param rides Тело, на котором оно едет: то его не замечает. 0 — ни на каком.
	 */
	public void lead(long body, Pose pose, float wayX, float wayY, float wayZ, float turnX, float turnY, float turnZ, float lowX, float lowY, float lowZ, float highX, float highY, float highZ, long rides) {
		ByteBuffer bytes = begin(39, 104);
		bytes.putLong(body);
		pose.write(bytes);
		bytes.putFloat(wayX);
		bytes.putFloat(wayY);
		bytes.putFloat(wayZ);
		bytes.putFloat(turnX);
		bytes.putFloat(turnY);
		bytes.putFloat(turnZ);
		bytes.putFloat(lowX);
		bytes.putFloat(lowY);
		bytes.putFloat(lowZ);
		bytes.putFloat(highX);
		bytes.putFloat(highY);
		bytes.putFloat(highZ);
		bytes.putLong(rides);
	}

	/**
	 * Новый шарнир. Номер выдаёт Java, как у тел.
	 *
	 * @param a Тело первого конца; 0 — мир.
	 * @param aPointX Точка и поворот на нём.
	 * @param loose Свободные оси: биты сдвигов x, y, z и поворотов x, y, z первого конца. Остальные заперты.
	 * @param collide Сталкиваются ли соединённые: тело с телом, а если второй — мир, то тело с рельефом.
	 * @param swing На сколько радиан была повёрнута единственная вращающаяся ось, вместе с полными оборотами: шарнир ставят заново.
	 */
	public void joint(long joint, long a, long aPointX, long aPointY, long aPointZ, int aTurnX, int aTurnY, int aTurnZ, int aTurnW, long b, long bPointX, long bPointY, long bPointZ, int bTurnX, int bTurnY, int bTurnZ, int bTurnW, int loose, boolean collide, float swing) {
		ByteBuffer bytes = begin(40, 110);
		bytes.putLong(joint);
		bytes.putLong(a);
		bytes.putLong(aPointX);
		bytes.putLong(aPointY);
		bytes.putLong(aPointZ);
		bytes.putInt(aTurnX);
		bytes.putInt(aTurnY);
		bytes.putInt(aTurnZ);
		bytes.putInt(aTurnW);
		bytes.putLong(b);
		bytes.putLong(bPointX);
		bytes.putLong(bPointY);
		bytes.putLong(bPointZ);
		bytes.putInt(bTurnX);
		bytes.putInt(bTurnY);
		bytes.putInt(bTurnZ);
		bytes.putInt(bTurnW);
		bytes.put((byte) loose);
		bytes.put((byte) (collide ? 1 : 0));
		bytes.putFloat(swing);
	}

	/** Пределы оси: блоков или радиан. */
	public void limit(long joint, int axis, float low, float high) {
		ByteBuffer bytes = begin(41, 17);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.putFloat(low);
		bytes.putFloat(high);
	}

	/** Отпустить или запереть ось. */
	public void loose(long joint, int axis, boolean free) {
		ByteBuffer bytes = begin(42, 10);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.put((byte) (free ? 1 : 0));
	}

	/** Мотор: держит скорость оси, не прикладывая больше {@code most}. У всех приводов это Н или Н·м, а меньше нуля — собственные веса того, что они двигают: −4 — вчетверо сильнее веса. */
	public void motor(long joint, int axis, float speed, float most) {
		ByteBuffer bytes = begin(43, 17);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.putFloat(speed);
		bytes.putFloat(most);
	}

	/** Пружина к положению {@code to}. */
	public void spring(long joint, int axis, float to, float stiffness, float damping, float most) {
		ByteBuffer bytes = begin(44, 25);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.putFloat(to);
		bytes.putFloat(stiffness);
		bytes.putFloat(damping);
		bytes.putFloat(most);
	}

	/** Снять привод с оси. */
	public void idle(long joint, int axis) {
		ByteBuffer bytes = begin(45, 9);
		bytes.putLong(joint);
		bytes.put((byte) axis);
	}

	/** От какой силы (Н) и какого момента (Н·м) шарнир ломается. */
	public void strength(long joint, float force, float torque) {
		ByteBuffer bytes = begin(46, 16);
		bytes.putLong(joint);
		bytes.putFloat(force);
		bytes.putFloat(torque);
	}

	public void detach(long joint) {
		ByteBuffer bytes = begin(47, 8);
		bytes.putLong(joint);
	}

	/** Дойти до положения {@code to} не быстрее {@code speed} и стоять там. */
	public void reach(long joint, int axis, float to, float speed, float most) {
		ByteBuffer bytes = begin(48, 21);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.putFloat(to);
		bytes.putFloat(speed);
		bytes.putFloat(most);
	}

	/** Пружина к положению {@code to}, которая качается {@code hertz} раз в секунду, что тяжёлая деталь, что лёгкая; {@code damping}: 1 — без качаний. */
	public void swing(long joint, int axis, float to, float hertz, float damping, float most) {
		ByteBuffer bytes = begin(49, 25);
		bytes.putLong(joint);
		bytes.put((byte) axis);
		bytes.putFloat(to);
		bytes.putFloat(hertz);
		bytes.putFloat(damping);
		bytes.putFloat(most);
	}

	/** Коробка мира, внутри которой деталь, соединённая с миром, его не задевает: здесь сел корабль, а сквозь него она ходила и в полёте. */
	public void clear(long joint, long lowX, long lowY, long lowZ, long highX, long highY, long highZ) {
		ByteBuffer bytes = begin(56, 56);
		bytes.putLong(joint);
		bytes.putLong(lowX);
		bytes.putLong(lowY);
		bytes.putLong(lowZ);
		bytes.putLong(highX);
		bytes.putLong(highY);
		bytes.putLong(highZ);
	}

	/**
	 * Новая верёвка. Номер выдаёт Java, как у тел.
	 *
	 * @param rest Сколько её выдано, блоков.
	 * @param firmness С какой силой она сопротивлялась бы, растянись вдвое, Н.
	 * @param strength От какой силы рвётся, Н.
	 */
	public void cord(long cord, Tie a, Tie b, float rest, float firmness, float strength) {
		ByteBuffer bytes = begin(50, 110);
		bytes.putLong(cord);
		a.write(bytes);
		b.write(bytes);
		bytes.putFloat(rest);
		bytes.putFloat(firmness);
		bytes.putFloat(strength);
	}

	/** Перецепить конец: 0 — первый, 1 — второй. Конец в руке можно вести каждый тик: спящих будит не это, а натяжение. */
	public void hitch(long cord, int end, Tie to) {
		ByteBuffer bytes = begin(51, 54);
		bytes.putLong(cord);
		bytes.put((byte) end);
		to.write(bytes);
	}

	/**
	 * Лебёдка на верёвке.
	 *
	 * @param speed Блоков в секунду: больше нуля — выбирает, меньше — отпускает. Ноль — держит тормоз.
	 * @param most С какой силой выбирает, Н. Тормоз держит любую.
	 * @param least Короче и длиннее этого она верёвку не сделает.
	 */
	public void reel(long cord, float speed, float most, float least, float greatest) {
		ByteBuffer bytes = begin(52, 24);
		bytes.putLong(cord);
		bytes.putFloat(speed);
		bytes.putFloat(most);
		bytes.putFloat(least);
		bytes.putFloat(greatest);
	}

	/** Выдать столько верёвки, блоков. */
	public void pay(long cord, float rest) {
		ByteBuffer bytes = begin(53, 12);
		bytes.putLong(cord);
		bytes.putFloat(rest);
	}

	/** Проложить верёвку по этим изгибам: так она шла, когда мир сохраняли. Те, под которыми блока уже нет, пропускаются, а о земле, которая ещё не пришла, движок верит на слово и проверит, когда придёт. */
	public void lay(long cord, Bends bends) {
		ByteBuffer bytes = begin(54, 8 + bends.size());
		bytes.putLong(cord);
		bends.write(bytes);
	}

	public void untie(long cord) {
		ByteBuffer bytes = begin(55, 8);
		bytes.putLong(cord);
	}

	/**
	 * Тяга на блоке: винт, шар, ракета, маховик. Давать после секции, где этот блок; с тем же номером — вместо прежнего устройства. Не станет блока — не станет и её.
	 *
	 * @param slot Которое это устройство у своего блока.
	 * @param atX Где приложена, в координатах тела.
	 * @param wayX Куда толкает: единичный вектор, а ноль — только вращает.
	 * @param twistX Момент на единицу силы, блоков.
	 * @param world Оси мира, а не тела.
	 * @param medium За что держится: 0 — ни за что, 1 — за воздух, 2 — за жидкость.
	 * @param curve Сила, Н, от скорости вдоль {@code way}, блоков/с.
	 * @param power Какую долю её взять; меньше нуля — обратный ход.
	 * @param obeys Слушается ли штурвала и от какой доли до какой тот вправе просить.
	 */
	public void thrust(long body, int cellX, int cellY, int cellZ, int slot, long atX, long atY, long atZ, float wayX, float wayY, float wayZ, float twistX, float twistY, float twistZ, boolean world, int medium, Curve curve, float power, boolean obeys, float least, float most) {
		ByteBuffer bytes = begin(57, 84 + curve.size());
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putLong(atX);
		bytes.putLong(atY);
		bytes.putLong(atZ);
		bytes.putFloat(wayX);
		bytes.putFloat(wayY);
		bytes.putFloat(wayZ);
		bytes.putFloat(twistX);
		bytes.putFloat(twistY);
		bytes.putFloat(twistZ);
		bytes.put((byte) (world ? 1 : 0));
		bytes.put((byte) medium);
		curve.write(bytes);
		bytes.putFloat(power);
		bytes.put((byte) (obeys ? 1 : 0));
		bytes.putFloat(least);
		bytes.putFloat(most);
	}

	/**
	 * Пластина, на которую давит поток: крыло, парус, парашют, руль.
	 *
	 * @param normalX Поперёк пластины, единичный.
	 * @param area Блоков².
	 * @param aspect Квадрат размаха на площадь.
	 * @param tilt На столько радиан её вправе повернуть штурвал.
	 */
	public void wing(long body, int cellX, int cellY, int cellZ, int slot, long atX, long atY, long atZ, float normalX, float normalY, float normalZ, float area, float aspect, float tilt) {
		ByteBuffer bytes = begin(58, 69);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putLong(atX);
		bytes.putLong(atY);
		bytes.putLong(atZ);
		bytes.putFloat(normalX);
		bytes.putFloat(normalY);
		bytes.putFloat(normalZ);
		bytes.putFloat(area);
		bytes.putFloat(aspect);
		bytes.putFloat(tilt);
	}

	/**
	 * Гироскоп: вращает корабль, ни на что не опираясь.
	 *
	 * @param most Самый большой момент, Н·м.
	 * @param level Без штурвала — выравнивать палубу и гасить вращение.
	 */
	public void gyro(long body, int cellX, int cellY, int cellZ, int slot, float most, boolean level, boolean still) {
		ByteBuffer bytes = begin(59, 27);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putFloat(most);
		bytes.put((byte) (level ? 1 : 0));
		bytes.put((byte) (still ? 1 : 0));
	}

	/**
	 * Штурвал: чего хотят от корабля. У тела действует один, первый по порядку клеток.
	 *
	 * @param given Что из этого велено: биты скоростей x, y, z, вращений x, y, z и верха.
	 * @param wayX Блоков/с и рад/с, вдоль осей корабля.
	 * @param upX Куда в мире смотреть его верху.
	 * @param pace Разгонять не резче, блоков/с².
	 */
	public void helm(long body, int cellX, int cellY, int cellZ, int slot, int given, float wayX, float wayY, float wayZ, float turnX, float turnY, float turnZ, float upX, float upY, float upZ, float pace) {
		ByteBuffer bytes = begin(60, 62);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.put((byte) given);
		bytes.putFloat(wayX);
		bytes.putFloat(wayY);
		bytes.putFloat(wayZ);
		bytes.putFloat(turnX);
		bytes.putFloat(turnY);
		bytes.putFloat(turnZ);
		bytes.putFloat(upX);
		bytes.putFloat(upY);
		bytes.putFloat(upZ);
		bytes.putFloat(pace);
	}

	/**
	 * Погода и поля там, где сейчас тело. Держатся, пока не скажут иное.
	 *
	 * @param windX Ветер сверх общего ветра мира, блоков/с.
	 * @param pullX Ускорение, блоков/с².
	 */
	public void climate(long body, float windX, float windY, float windZ, float pullX, float pullY, float pullZ) {
		ByteBuffer bytes = begin(64, 32);
		bytes.putLong(body);
		bytes.putFloat(windX);
		bytes.putFloat(windY);
		bytes.putFloat(windZ);
		bytes.putFloat(pullX);
		bytes.putFloat(pullY);
		bytes.putFloat(pullZ);
	}

	/** Снять устройство, если оно ещё есть. Тело 0 — ленту с рельефа. */
	public void unfit(long body, int cellX, int cellY, int cellZ, int slot) {
		ByteBuffer bytes = begin(61, 21);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
	}

	/**
	 * Груз сверх веса самих блоков: вода в баке, лопасти на подшипнике. Коробка, набитая ровно.
	 *
	 * @param atX Её середина, в координатах тела.
	 * @param sidesX Стороны вдоль осей тела, блоков; ноль — вся масса в одной точке.
	 * @param mass Кг.
	 */
	public void ballast(long body, int cellX, int cellY, int cellZ, int slot, long atX, long atY, long atZ, float sidesX, float sidesY, float sidesZ, float mass) {
		ByteBuffer bytes = begin(62, 61);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putLong(atX);
		bytes.putLong(atY);
		bytes.putLong(atZ);
		bytes.putFloat(sidesX);
		bytes.putFloat(sidesY);
		bytes.putFloat(sidesZ);
		bytes.putFloat(mass);
	}

	/**
	 * Бегущая поверхность блока: лента, гусеница, каток. Тело 0 — рельеф, и снимает её тогда тоже {@code Unfit}.
	 *
	 * @param slideX Скорость всех граней разом, блоков/с, в осях тела.
	 * @param turnX Лента вокруг блока: у грани, что смотрит вдоль {@code n}, скорость {@code turn × n}.
	 * @param friction Своё трение; меньше нуля — как у материала.
	 */
	public void belt(long body, int cellX, int cellY, int cellZ, int slot, float slideX, float slideY, float slideZ, float turnX, float turnY, float turnZ, float friction) {
		ByteBuffer bytes = begin(63, 49);
		bytes.putLong(body);
		bytes.putInt(cellX);
		bytes.putInt(cellY);
		bytes.putInt(cellZ);
		bytes.put((byte) slot);
		bytes.putFloat(slideX);
		bytes.putFloat(slideY);
		bytes.putFloat(slideZ);
		bytes.putFloat(turnX);
		bytes.putFloat(turnY);
		bytes.putFloat(turnZ);
		bytes.putFloat(friction);
	}
}
