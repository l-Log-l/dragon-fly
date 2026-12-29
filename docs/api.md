# Аддон на Dragon Fly

Dragon Fly делает из постройки корабль: он летит, плывёт, падает и разбивается, а печи, сундуки и коровы на нём живут как ни в чём не бывало.
Аддон говорит, **что должно быть**: «дверь открывается на 90°, не быстрее 120° в секунду». Подобрать силу, погасить дрожь, сохранить и разослать
игрокам — дело движка.

- [За пять минут](#за-пять-минут) — от пустой папки до первого аддона.
- [Два адреса](#два-адреса) — единственное, что стоит понять заранее.
- [Рецепты](#рецепты) — «хочу дверь, лифт, магнит, метеорит».
- [Справочник](api-reference.md) — всё, что есть, единицы, пределы и ловушки.

Код на этой странице — из [«Поваренной книги»](../addons/cookbook). Это настоящий мод: он собирается и проверяется в игре вместе с Dragon Fly, поэтому
рецепты не устаревают. Копируйте смело, он отдан в общее пользование (CC0).

![Кран поднимает ящик, магнит держит железо, вдали упал метеорит](media/cookbook.jpg)

## За пять минут

**1. Шаблон.** Его соберёт [генератор Fabric](https://fabricmc.net/develop/template/): Minecraft 1.21.11, в дополнительных настройках — Mojang Mappings. Все
имена Minecraft на этой странице — оттуда.

**2. Зависимость.** В `build.gradle`:

```groovy
repositories {
    maven { url = 'https://l-log-l.github.io/dragon-fly/maven' }
}

dependencies {
    modImplementation 'dev.dragonfly:dragonfly:2.0.0-alpha.8.4'
}
```

А в `fabric.mod.json`, в `depends`, — `"dragonfly": ">=2.0.0-alpha.8.4"`. Собирается аддон с одним API, поэтому случайно залезть в нутро нельзя, а
`runClient` запускает игру с самим модом: обо всём этом позаботится та же строка.

**3. Код.** Перо подбрасывает то, на чём стоишь. Зовём этот метод из `onInitialize`:

<!-- рецепт: Toss toss -->
```java
public static void register() {
    UseItemCallback.EVENT.register((player, level, hand) -> {
        Construct ship = Construct.under(player);
        if (ship == null || !player.getItemInHand(hand).is(Items.FEATHER)) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide()) {
            // импульс — масса на скорость: и плот, и крепость подлетят на пять блоков в секунду
            ship.body().applyImpulse(new Vec3(0, ship.body().mass() * 5, 0));
        }
        return InteractionResult.SUCCESS;
    });
}
```

**4. Проверяем.** `./gradlew runClient`, творческий мир, плот из досок. Щёлкните по нему киянкой из вкладки Dragon Fly, встаньте на него с пером в руке —
и ещё раз правой кнопкой.

## Два адреса

Блоки корабля — настоящие блоки того же измерения. Стоят они далеко за краем мира, **во дворе**: там горит печь и лежат вещи в сундуке. А видят их,
ходят по ним и врезаются ими там, где корабль сейчас, — **в мире**.

Поэтому у каждого места на корабле два адреса. `BlockPos` его блока — всегда двор. Он не меняется, куда бы корабль ни плыл, и запоминать надо именно
его. `Vec3` игрока, моба, взрыва — всегда мир.

| Есть | Нужно | Как |
|---|---|---|
| место блока | чей он | `Construct.at(level, pos)`; `null` — обычный блок мира |
| игрок или моб | на чём он едет | `Construct.under(entity)` |
| место любого блока | где в мире его середина | `Construct.toWorld(level, pos)` |
| точка мира | какой это блок корабля | `ship.toYard(point)` |
| сторона, куда смотрит блок | куда это на самом деле | `ship.turnToWorld(side)` |
| место на корабле | с какой скоростью оно едет | `ship.velocityAt(at)` |
| коробка мира | кто рядом | `Construct.near(level, box)` |

Обычный код почти всегда работает сам:

- `level.getBlockState(pos)`, `setBlock`, сундуки, редстоун — с адресом двора, как с любым другим.
- `level.clip(…)` видит корабли. Точка встречи в ответе — в мире, а блок — во дворе.
- `player.distanceToSqr(…)`, `pos.closerToCenterThan(…)` и другие расстояния игры понимают оба адреса.
- Вещь, выпавшая из блока корабля, и звук, который он издал, окажутся там, где корабль виден.

## Рецепты

| Хочу | Рецепт |
|---|---|
| толкнуть корабль | [перо](#за-пять-минут) |
| собрать корабль и посадить | [стержень](#собрать-и-посадить) |
| толкать его постоянно | [двигатель](#двигатель) |
| винт, воздушный шар, крыло, гироскоп | [без кода](#винт-шар-и-крыло-без-кода) |
| чтобы корабль слушался игрока | [штурвал](#штурвал) |
| дверь, мельницу, лифт, поршень | [привод](#подшипник-и-лифт) |
| кран | [лебёдка](#лебёдка) |
| притянуть издалека и отпустить | [магнит](#магнит) |
| корабль, которого в мире не было | [метеорит](#метеорит) |
| существо из блоков | [змея](#змея) |
| хозяина, топливо, счётчик — своё на корабле | [хозяин](#хозяин) |
| землю, которую не разбить | [приват](#приват) |
| нарисовать своё вместе с кораблём | [имя над кораблём](#имя-над-кораблём) |
| вернуться туда, что давно уплыло | [дом](#дом-который-уплыл) |
| тяжёлый, скользкий или пружинистый блок без кода | [пробка](#материал-без-кода) |
| настройки для игроков и операторов | [страница](#страница-настроек) |
| проверить всё это без рук | [проверка](#проверка) |

### Собрать и посадить

Вихревой стержень спускает постройку, а корабль сажает.

<!-- рецепт: Wand wand -->
```java
public static void register() {
    UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
        if (!player.getItemInHand(hand).is(Items.BREEZE_ROD)) {
            return InteractionResult.PASS;
        }
        if (level instanceof ServerLevel world && player instanceof ServerPlayer who) {
            Construct ship = Construct.at(world, hit.getBlockPos());
            try {
                if (ship == null) {
                    Construct.launch(world, hit.getBlockPos(), who);
                } else {
                    ship.land(who);
                }
            } catch (AssemblyException refused) {
                // нельзя: слишком большая, чужая, место занято — причина уже на языке игрока
                who.displayClientMessage(refused.reason(), true);
            }
        }
        return InteractionResult.SUCCESS;
    });
}
```

- `launch` берёт всё, что связано с блоком гранью или ребром, кроме земли: камень и песок под домом останутся на месте.
- Нельзя — придёт `AssemblyException`, и причина в ней уже на языке игрока.
- Чанк только что подняли с диска — бывает отказ «место ещё не загружено»: рамки и картины приходят позже блоков. Попробуйте в следующем тике.
- Посадка занимает секунду-другую: корабль сам подойдёт к сетке мира. Быстрее 5 блоков в секунду он не сядет.
- Передали игрока — проверятся и его права. Без него собирает «сам мир»: редстоун, команда, другой мод.

### Двигатель

Блок толкает корабль туда, куда смотрит, и тем сильнее, чем сильнее сигнал. Что он делает, говорят один раз, а тянет дальше сам движок: и на другом конце
света, и после перезапуска. `work` здесь зовёт [заготовка](../addons/cookbook/src/main/java/dev/dragonfly/cookbook/MachineBlock.java) обычного блока от
редстоуна, и Dragon Fly в ней нет вовсе.

<!-- рецепт: ThrusterBlock thruster -->
```java
static void register() {
    Devices.define(Cookbook.THRUSTER, (level, pos, state) ->
            Thrust.along(state.getValue(FACING)).newtons(FORCE).power(level.getBestNeighborSignal(pos) / 15.0));
}

@Override
int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
    // сила зависит от соседа, а о чужих блоках корабль сам не догадается: пусть спросит снова
    Devices.changed(level, pos);
    return 0;
}
```

- **Спрашивают блок, только когда что-то сменилось:** корабль собрали или загрузили, блок поставили, сменилось его состояние, блок-сущность сказала игре
  `setChanged()`. Зависит сила от соседа, погоды или времени — скажите `Devices.changed`. Звать можно хоть каждый тик: то же самое ничего не стоит.
- Сила — в ньютонах. На весу корабль держат `mass() * 9.81`, а блок камня весит 2600 кг.
- Толкает за край — корабль повернётся, за середину — нет.
- `Devices.force(level, pos)` — с какой силой блок тянет сейчас, и у игрока тоже: по ней крутят винт, пускают огонь и жгут топливо.
- Нужен один толчок — `applyImpulse`, как у [пера](#за-пять-минут). Своя физика, которой в устройствах нет, — `applyForce` каждый тик.

### Винт, шар и крыло без кода

Если по самому блоку видно, что он делает, хватит датапака — `data/МОД/dragonfly/devices/flying.json`. Кода у этих четырёх в книге нет вовсе, только вид и
название.

<!-- рецепт: flying.json -->
```json
[
    {
        "blocks": "dragonfly_cookbook:propeller",
        "thrust": { "along": "facing", "newtons": 150000, "fades": 30, "steered": [-1, 1] }
    },
    {
        "blocks": "dragonfly_cookbook:balloon",
        "lift": { "kilograms": 2000, "steered": true }
    },
    {
        "blocks": "dragonfly_cookbook:wing",
        "wing": { "across": "facing", "area": 10, "aspect": 6, "rudder": 20 }
    },
    {
        "blocks": "dragonfly_cookbook:gyroscope",
        "gyro": { "newton_meters": 1000000, "level": true, "still": true }
    }
]
```

- `along: "facing"` — тянет туда, куда смотрит: это свойство блока. Можно назвать и сторону — `"up"`.
- `fades` — на такой скорости сила сойдёт на нет: быстрее своей струи винт корабль не разгонит.
- `steered` — сколько тянуть, решает [штурвал](#штурвал). Без него такое устройство молчит.
- Шар несёт две тонны, а чем выше, тем меньше: держится он за воздух. Тонна — это неполных полтора блока досок.
- Крыло вдесятеро больше, чем на вид. Воздух здесь настоящий, а корабли — из цельных брёвен.
- Гироскоп поворачивает, ни во что не упираясь. Без штурвала сам держит палубу ровно (`level`) и гасит вращение (`still`), а со штурвалом помогает
  рулить тем, у кого винтов мало.
- Датапак важнее кода: так сборка настраивает под себя и чужой мод. Все поля — в [справочнике](api-reference.md#устройства-без-кода).

### Штурвал

Щёлкнули — и корабль слушается ваших клавиш, присели — отпустили. Кому из двигателей сколько тянуть, решает движок.

<!-- рецепт: HelmBlock helm -->
```java
static void register() {
    Devices.define(Cookbook.HELM, (level, pos, state) -> level.getBlockEntity(pos) instanceof Wheel wheel
            ? Helm.facing(state.getValue(FACING)).keys(wheel.keys, 12, 5, 30) : null);
}

/** Что помнит штурвал. На диск это не пишется: вышел из игры — отпустил. */
static final class Wheel extends BlockEntity {
    private @Nullable ServerPlayer pilot;
    /** Никто не держит — ничего не нажато, и корабль стоит на месте. */
    private Input keys = Input.EMPTY;

    Wheel(BlockPos pos, BlockState state) {
        super(Cookbook.WHEEL, pos, state);
    }

    void tick() {
        Input now = pilot == null ? Input.EMPTY : pilot.getLastClientInput();
        if (pilot != null && (now.shift() || !pilot.isAlive() || !reaches(pilot, this))) {
            take(null);
            now = Input.EMPTY;
        }
        if (!now.equals(keys)) {
            keys = now;
            // этого довольно: о своих блоках-сущностях корабль узнаёт сам и спросит штурвал заново
            setChanged();
        }
    }

    void take(@Nullable ServerPlayer next) {
        if (pilot != null) {
            stand(pilot, false);
        }
        if (next != null) {
            stand(next, true);
        }
        pilot = next;
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        // сломали, посадили корабль или собрали новый: там это уже другой штурвал
        take(null);
    }
}
```

![Дирижабль из книги: палуба на четырёх стойках под клетчатой оболочкой](media/airship.jpg)

Этот дирижабль есть в книге: `/place template dragonfly_cookbook:airship`, киянкой по палубе — и к штурвалу. Вперёд и назад — ход, влево и вправо —
поворот, прыжок — вверх, бег — вниз.

- **Кормовых винтов мало:** на повороте корабль занесёт, как лодку. Поставьте пару поперечных поближе к середине — они и удержат. А кормовые разнесите пошире:
  ими он поворачивает.
- Сил штурвал не добавляет. Не хватает на всё — сперва держит палубу, потом курс, а уже потом высоту и ход.
- Клавиши не обязательны: `forward`, `turn`, `up` по одному — это уже автопилот. Чего не сказали, то свободно.
- Поворачивать нечем — помогут гироскоп, `Gyro.of(100_000)`, или руль: крыло, у которого есть `rudder`.
- Чтобы рулевой не ушёл с палубы, пока правит, [штурвал книги](../addons/cookbook/src/main/java/dev/dragonfly/cookbook/HelmBlock.java) держит ему ноги. Это
  обычный Minecraft.

### Подшипник и лифт

Привод отделяет то, что держится за блок перед ним, и двигает. Пропал сигнал — возвращает и сажает обратно.

<!-- рецепт: MoverBlock mover -->
```java
/** Каким соединением держать. */
abstract Joint.Plan join(Hook here, Hook there, Direction way);

/** Каким мотором двигать: есть сигнал — работать, нет — вернуться в {@code home}. */
abstract Motor motor(int signal, double home);

/** Ближайшее место, где можно остановиться. */
abstract double home(double position);

@Override
int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
    // своё соединение: за этот же блок может держаться и чужое, если он сам на чьём-то подшипнике
    Joint joint = Joint.at(level, pos).stream().filter(one -> pos.equals(one.a().pos())).findFirst().orElse(null);
    if (joint == null) {
        if (signal == 0) {
            return 0;
        }
        // оба блока пока стоят вместе, и соединение ждёт. Уедет один — крючок уедет за ним
        joint = join(Hook.block(pos, way), Hook.block(pos.relative(way)), way).add(level);
    }
    BlockPos held = joint.b().pos();
    Construct part = Construct.at(level, held);
    if (part == null && Construct.aboard(held)) {
        // рядом давно никого, и она легла на диск: подождём
        return 20;
    }
    boolean apart = part != Construct.at(level, pos);
    if (signal > 0 && !apart) {
        try {
            // забрать всё, что держится за тот блок. Стена, на которой висит сам привод, остаётся: она не дальше него
            int ahead = way.getAxisDirection().getStep();
            Construct.launch(level, held, at -> at.subtract(pos).get(way.getAxis()) * ahead <= 0);
        } catch (AssemblyException refused) {
            level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 1, 1.2F);
            return 0;
        }
    }
    double home = home(joint.position());
    // мотор включают один раз, дальше он работает сам. Такой же, какой уже стоит, ничего не меняет
    joint.motor(motor(signal, home));
    if (signal == 0 && (!apart || Math.abs(joint.position() - home) < 0.01)) {
        if (!apart || Construct.aboard(pos)) {
            // уже блоки мира, а на корабле пусть держит мотор
            return 0;
        }
        try {
            part.land();
        } catch (AssemblyException busy) {
            // ещё движется или место занято: попробует снова
        }
    }
    return 2;
}
```

Остаётся сказать, как именно двигать. Подшипник крутит:

<!-- рецепт: BearingBlock bearing -->
```java
@Override
Joint.Plan join(Hook here, Hook there, Direction way) {
    return Joint.hinge(here, there, way);
}

@Override
Motor motor(int signal, double home) {
    return signal > 0 ? Motor.speed(signal * 6) : Motor.reach(home, 90);
}

/** Встать блоками можно только ровно, поэтому довернёт до ближайшей четверти. */
@Override
double home(double position) {
    return Math.round(position / 90) * 90;
}
```

А лифт возит, и этаж — это сила сигнала:

<!-- рецепт: LiftBlock lift -->
```java
@Override
Joint.Plan join(Hook here, Hook there, Direction way) {
    return Joint.slider(here, there, way).range(0, 15);
}

@Override
Motor motor(int signal, double home) {
    return Motor.reach(signal, 3);
}

@Override
double home(double position) {
    return 0;
}
```

- Мотор включают один раз, дальше он работает сам и после перезапуска. Повторить тот же приказ не вредно и ничего не стоит.
- Сила у мотора не бесконечная: обычно вчетверо больше веса того, что он двигает. Упёрся — стоит и давит. Своя — `.strength(5000)`.
- **Исключайте всё, что не перед приводом,** а не только его самого: стена вокруг касается того, что на нём, рёбрами, и уехала бы следом.
- Соединение само следит за своими блоками: постройку собрали, корабль сел или раскололся — оно переехало с ними. Сломали блок — его нет.
- Дверь — та же петля: `.range(0, 90)` и `Motor.reach(90, 120)`. Пружина подвески — `Motor.spring(0, 2, 0.5)`: качнётся дважды в секунду и быстро
  успокоится, а подбирать жёсткость под вес не надо.

### Лебёдка

Наматывает верёвки, которые к ней привязаны. Верёвка огибает балки, поэтому кран получается сам.

<!-- рецепт: WinchBlock winch -->
```java
@Override
int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
    boolean busy = false;
    for (Rope rope : Rope.at(level, pos)) {
        if (signal > 0) {
            // до последнего блока; тяжелее, чем по силам, не поднимет, но и не уронит: держит тормоз
            rope.reel(1, signal * SPEED, signal * FORCE);
        } else if (rope.span() > rope.length() - 1) {
            rope.reel(256, 2);
            busy = true;
        } else {
            // верёвка провисла на целый блок — значит, груз лежит
            rope.stop();
        }
    }
    return busy ? 2 : 0;
}
```

- Привязать верёвку из кода — `Rope.tie(Hook.block(boom), Hook.block(crate)).length(12).add(level)`.
- `rope.tension()` — сила натяжения: готовые весы.
- Игрок вяжет её мотком сам. К какому блоку можно, говорит метка `dragonfly:rope_posts`, и лебёдка в неё внесена.

### Магнит

Ищет железо лучом, тянет к себе, а когда оно прилипло — держит сваркой с пределом прочности.

<!-- рецепт: MagnetBlock magnet -->
```java
@Override
int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
    Joint grip = Joint.at(level, pos).stream().filter(one -> pos.equals(one.a().pos())).findFirst().orElse(null);
    if (signal == 0) {
        if (grip != null) {
            grip.remove();
        }
        return 0;
    }
    if (grip != null) {
        return 0;
    }
    Construct ship = Construct.at(level, pos);
    // дальше — в мире: магнит и железо могут быть на разных кораблях
    Vec3 face = Construct.toWorld(level, Vec3.atCenterOf(pos).relative(way, 0.501));
    Vec3 look = ship == null ? way.getUnitVec3() : ship.turnToWorld(way);
    // обычный луч игры видит и корабли: точка встречи — в мире, а блок — тот самый, во дворе
    BlockHitResult hit = level.clip(new ClipContext(face, face.add(look.scale(REACH)),
            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
    Construct prey = Construct.at(level, hit.getBlockPos());
    if (prey == null || prey == ship || !level.getBlockState(hit.getBlockPos()).is(MAGNETIC)) {
        return 2;
    }
    double gap = hit.getLocation().distanceTo(face);
    Vec3 drift = prey.velocityAt(face).subtract(ship == null ? Vec3.ZERO : ship.velocityAt(face));
    if (gap < 0.1 && drift.length() < 0.5) {
        // прилипло. Схвати он железо на лету, остановить его пришлось бы за один тик, и сварка бы лопнула
        Joint.weld(Hook.block(pos, way), Hook.block(hit.getBlockPos())).strength(signal * FORCE).add(level);
        return 0;
    }
    // чем ближе, тем сильнее. Но лёгкое не швырять и тяжёлое не разгонять: с размаху железо разбило бы сам магнит
    double force = drift.dot(look) < -3 ? 0 : Math.min(signal * FORCE * (1 - gap / REACH), prey.body().mass() * 40);
    Vec3 pull = look.scale(-force);
    prey.body().applyForce(pull, hit.getLocation());
    if (ship != null) {
        // с какой силой он тянет, с такой же тянут и его
        ship.body().applyForce(pull.reverse(), face);
    }
    return 1;
}
```

- Две конструкции тянут друг друга — силу надо приложить к обеим. Иначе корабль с магнитом полетит, ухватившись за собственный груз.
- **Варить стоит только спокойное.** Сварка останавливает груз за один тик, а на это нужна сила в десятки его весов.

### Метеорит

Собран из ничего, летит, бьётся, взрывается один раз.

<!-- рецепт: Meteor meteor -->
```java
/** Не остыл ли он ещё: взрывается только первый удар. */
private static final ConstructData<Boolean> HOT = ConstructData.create(Cookbook.id("hot"), Codec.BOOL, false);

/** Зажигает его в небе так, чтобы упал он сюда. */
public static Construct fall(ServerLevel level, Vec3 target) throws AssemblyException {
    Blueprint ball = new Blueprint();
    for (BlockPos at : BlockPos.betweenClosed(-2, -2, -2, 2, 2, 2)) {
        if (at.distSqr(BlockPos.ZERO) <= 6) {
            ball.set(at, (at.equals(BlockPos.ZERO) ? Blocks.RAW_IRON_BLOCK : Blocks.MAGMA_BLOCK).defaultBlockState());
        }
    }
    // лететь ему две секунды, и всё это время тяготение прибавляет: откуда бросить, считают как в учебнике
    Vec3 speed = new Vec3(25, -55, 12);
    Construct meteor = Construct.build(level, ball, target.subtract(speed.scale(2)).add(0, 9.81 * 2 * 2 / 2, 0));
    meteor.set(HOT, true);
    meteor.body().setVelocity(speed);
    meteor.body().setSpin(new Vec3(90, 40, 0));
    return meteor;
}

public static void register() {
    ConstructEvents.HIT.register(hit -> {
        // ударов в мире много, поэтому сначала — то, что проверить дешевле
        if (hit.speed() < 10) {
            return;
        }
        for (Construct one : hit.constructs()) {
            if (one.get(HOT)) {
                one.set(HOT, false);
                Vec3 at = hit.point();
                int power = CookbookSettings.METEOR.get();
                hit.level().explode(null, at.x, at.y, at.z, power, Level.ExplosionInteraction.TNT);
            }
        }
    });
}
```

- Чертёж можно и загрузить: `Blueprint.load(level, id)` берёт файл блока структуры.
- Ударов в мире бывают сотни за тик, поэтому первая проверка в `HIT` должна быть самой дешёвой.
- Вдали от игроков мир стоит, и корабли в нём тоже. Метеорит за горизонтом повиснет, пока туда кто-нибудь не придёт.

### Змея

Звенья на петлях, а мышцы — пружины, чьё место бежит волной. Ног нет, и она ползёт: дальше трение делает всё само.

<!-- рецепт: Snake snake -->
```java
/** Которое это звено от головы; меньше нуля — не змея. */
private static final ConstructData<Integer> LINK = ConstructData.create(Cookbook.id("link"), Codec.INT, -1);

/** Складывает её на землю: головой на восток, звено за звеном. */
public static List<Construct> lay(ServerLevel level, Vec3 head, int links) throws AssemblyException {
    List<Construct> snake = new ArrayList<>();
    BlockPos front = null;
    for (int i = 0; i < links; i++) {
        Vec3 at = head.subtract(i, 0, 0);
        BlockState state = (i == 0 ? Blocks.CARVED_PUMPKIN : Blocks.HAY_BLOCK).defaultBlockState();
        Construct link = Construct.build(level, new Blueprint().set(BlockPos.ZERO, state), at);
        link.set(LINK, i);
        BlockPos block = link.toYard(BlockPos.containing(at));
        if (front != null) {
            // сустав — на грани между звеньями: гнётся вверх и вниз
            Joint.hinge(Hook.block(front, Direction.WEST), Hook.block(block), Direction.SOUTH)
                    .range(-60, 60).add(level);
        }
        front = block;
        snake.add(link);
    }
    return snake;
}

public static void register() {
    ConstructEvents.TICK.register(link -> {
        int number = link.get(LINK);
        if (number < 0) {
            return;
        }
        double time = link.level().getGameTime() / 20.0;
        for (Joint joint : Joint.of(link)) {
            if (Construct.at(link.level(), joint.a().pos()) == link) {
                // мышца тянет сустав к своему месту в волне, а волна бежит от хвоста к голове
                joint.motor(Motor.spring(25 * Math.sin(Math.TAU * (time * 0.8 + number / 6.0)), 5, 1));
            }
        }
    });
}
```

- Соединённые вместе живут, вместе спят и вместе ложатся на диск. Искать остальных не надо, они в `construct.connected()`.
- Размах и частота волны — это и есть скорость. С такими числами выходит около 0,8 блока в секунду.

### Хозяин

На корабль можно записать что угодно: сохранится он — сохранится и это.

<!-- рецепт: Owners owner-data -->
```java
/** Кто собрал; {@code null} — никто: построен командой или редстоуном. Кусок, который отвалится, останется его же. */
public static final ConstructData<UUID> OWNER =
        ConstructData.<UUID>create(Cookbook.id("owner"), UUIDUtil.CODEC, null).inherited();
```

Кто собрал, того и корабль. Чужим его не взять, не разобрать и не сломать:

<!-- рецепт: Owners owners -->
```java
public static boolean may(Player player, Construct ship) {
    UUID owner = ship.get(OWNER);
    return owner == null || owner.equals(player.getUUID()) || !CookbookSettings.OWNERS.get();
}

public static void register() {
    ConstructEvents.ASSEMBLE.register(request -> {
        if (request.player() == null) {
            return;
        }
        if (request.from() == null) {
            // с этим корабль и появится
            request.set(OWNER, request.player().getUUID());
        } else if (!may(request.player(), request.from())) {
            request.refuse(Component.translatable("cookbook.dragonfly_cookbook.foreign"));
        }
    });
    // взять грави-пушкой, толкнуть, закрепить, посадить
    ConstructEvents.GRAB.register(Owners::may);
    // блоки корабля — настоящие блоки, поэтому о них говорят и обычные события
    PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
        Construct ship = Construct.at(level, pos);
        return ship == null || may(player, ship);
    });
}
```

- Обычные события Fabric о блоках корабля говорят как обо всех прочих, только адрес — во дворе.
- `inherited()` — отвалившийся кусок получит копию. Без него запись останется у целого.

### Приват

Врезаться в эту землю можно: корабль разобьётся об неё сам. Собрать из неё корабль — нельзя.

<!-- рецепт: Claims claims -->
```java
public void add(ServerLevel level, BoundingBox box) {
    boxes.add(box);
    setDirty();
    // кто уже рядом, того о защите спросили раньше: пусть спросит снова
    Protection.changed(level);
}

public static void register() {
    ConstructEvents.PROTECT.register((level, section, protection) -> {
        for (BoundingBox box : of(level).boxes) {
            if (box.intersects(section.minBlockX(), section.minBlockZ(), section.maxBlockX(), section.maxBlockZ())) {
                protection.where(box::isInside);
            }
        }
    });
    ConstructEvents.ASSEMBLE.register(request -> {
        List<BoundingBox> boxes = of(request.level()).boxes;
        request.forEachBlock(pos -> {
            if (boxes.stream().anyMatch(box -> box.isInside(pos))) {
                request.refuse(Component.translatable("cookbook.dragonfly_cookbook.claimed"));
            }
        });
    });
}
```

- О защите спрашивают заранее, секциями 16×16×16: в миг удара движку ждать некогда. Сменились границы — `Protection.changed(level)`.

### Имя над кораблём

Данные с пометкой `shown` сами доходят до игроков, которые видят корабль:

<!-- рецепт: ShipNames names -->
```java
/** Имя корабля. {@code shown}: его знают и те, кто корабль видит. */
public static final ConstructData<String> NAME =
        ConstructData.create(Cookbook.id("name"), Codec.STRING, "").shown(ByteBufCodecs.STRING_UTF8);

public static void register() {
    UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
        ItemStack tag = player.getItemInHand(hand);
        Component name = tag.get(DataComponents.CUSTOM_NAME);
        Construct ship = Construct.at(level, hit.getBlockPos());
        if (ship == null || name == null || !tag.is(Items.NAME_TAG)) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide()) {
            ship.set(NAME, name.getString());
            tag.consume(1, player);
        }
        return InteractionResult.SUCCESS;
    });
}
```

А у игрока рисуются вместе с ним:

<!-- рецепт: NamePlates plates -->
```java
public static void register() {
    ClientConstructEvents.DRAW.register(scene -> {
        // от имени в тенях толку нет, а по F1 игра прячет все имена
        if (scene.shadow() || !Minecraft.renderNames() || !CookbookSettings.NAMES.get()) {
            return;
        }
        for (Construct ship : Construct.all(scene.level())) {
            String name = ship.get(ShipNames.NAME);
            AABB box = ship.bounds();
            if (name.isEmpty() || !scene.sees(box.inflate(0, 1, 0))) {
                continue;
            }
            // где корабль виден в этом кадре, поэтому надпись едет без рывков. Висит она в мире и не кренится
            Vec3 over = ship.toWorld(ship.yard().getCenter()).add(0, box.getYsize() / 2, 0);
            scene.at(over, here -> here.nodes().submitNameTag(here.poses(), Vec3.ZERO, 0, Component.literal(name), true,
                    LightTexture.FULL_BRIGHT, here.camera().pos.distanceToSqr(over), here.camera()));
        }
    });
}
```

- Нарисовать своё у блока корабля — `scene.at(pos, here -> …)`: оси уже повёрнуты вместе с ним, свет — `LevelRenderer.getLightColor(level, pos)`.
- `scene.nodes()` — обычный сборщик игры. Под шейдерами рисунок отбросит и тень: ради неё событие зовут второй раз, с `scene.shadow()`.
- Блок-сущности и модели блоков едут с кораблём без этого. `DRAW` нужен лучам, меткам, приборам.
- Свой движок рисования берёт `ship.matrix(pos, camera)`. Так на корабле крутятся шестерни Create.

### Дом, который уплыл

Помнит блок, а не точку мира, и возвращает на палубу, где бы она ни была.

<!-- рецепт: Homes homes -->
```java
/** Запоминает блок у него под ногами. */
public void set(ServerPlayer player) {
    Vec3 floor = player.position().subtract(0, 0.5, 0);
    Construct ship = Construct.under(player);
    // у блока корабля адрес — во дворе, и он не меняется, куда бы корабль ни плыл
    floors.put(player.getUUID(), BlockPos.containing(ship == null ? floor : ship.toYard(floor)));
    setDirty();
}

/** Возвращает его туда. {@code false} — некуда. */
public boolean go(ServerPlayer player) {
    BlockPos floor = floors.get(player.getUUID());
    if (floor == null) {
        return false;
    }
    // корабль мог уйти далеко и лечь на диск: fetch поднимет его и дождётся
    if (Construct.fetch(player.level(), floor) == null && Construct.aboard(floor)) {
        return false;
    }
    Vec3 feet = Construct.toWorld(player.level(), Vec3.atBottomCenterOf(floor.above()));
    player.teleportTo(feet.x, feet.y, feet.z);
    return true;
}

public static void register() {
    // корабль собрали, посадили, от него отвалился кусок — у переехавших блоков новые адреса
    ConstructEvents.RELOCATED.register((level, moved) -> {
        Homes homes = of(level);
        homes.floors.replaceAll((who, floor) -> moved.apply(floor));
        homes.setDirty();
    });
}
```

- Рядом никого — корабль лежит на диске. `fetch` поднимет его и дождётся.
- Блоки переезжают, когда постройку собирают, сажают или раскалывают. Кто помнит чужие места, пусть слушает `RELOCATED`, а блок-сущность —
  реализует `Relocated`.

### Материал без кода

Блок любого мода и так весит и трётся: движок узнаёт материал по звуку и инструменту. Чтобы сказать точнее, хватит файла в датапаке —
`data/МОД/dragonfly/materials/cork.json`:

<!-- рецепт: cork.json -->
```json
{
    "density": 240,
    "friction": 0.6,
    "bounce": 0.5,
    "strength": 200,
    "debris": "wood",
    "blocks": [
        "dragonfly_cookbook:cork"
    ]
}
```

`density` — кг в целом блоке, `strength` — кДж, чтобы его разбить: у стекла 12, у камня 1000. [Все поля](api-reference.md#материалы).

### Страница настроек

Переключатель, ползунок, замок у того, кому менять нельзя, сеть и сохранение уже готовы. Остаётся назвать, что настраивают.

<!-- рецепт: CookbookSettings settings -->
```java
public final class CookbookSettings {
    private static final SettingsPage PAGE = SettingsPage.create(Cookbook.id("cookbook"), Items.KNOWLEDGE_BOOK);
    /** У каждого игрока своя: видеть ли имена кораблей. */
    public static final Setting<Boolean> NAMES = PAGE.player().toggle("names", true);
    /** Одна на мир: чужие корабли не трогать. */
    public static final Setting<Boolean> OWNERS = PAGE.world().toggle("owners", false);
    /** Тоже на мир: как сильно взрывается метеорит. */
    public static final Setting<Integer> METEOR = PAGE.world().number("meteor", 4, 0, 10);

    private CookbookSettings() {
    }

    /** Зовут из onInitialize: позже реестры закрыты. */
    public static void init() {
    }
}
```

- `CookbookSettings.NAMES.get()` — просто поле в памяти, читайте хоть каждый кадр. Узнать о перемене — `NAMES.then(on -> …)`.
- Подписи — в языковых файлах: `settings.МОД.страница`, `setting.МОД.имя`, а у настройки мира — `gamerule.МОД.имя`. [Все ключи](api-reference.md#настройки).

### Проверка

Fabric умеет запускать проверки в настоящем мире, а корабль в нём летает по-настоящему. Поэтому силу двигателя можно сверить с учебником.

<!-- рецепт: RecipesTest test -->
```java
/** Двигатель разгоняет корабль ровно с той силой, какую обещает, — за вычетом веса. */
@GameTest(maxTicks = 40, skyAccess = true)
public void a_thruster_lifts_its_ship(GameTestHelper test) throws AssemblyException {
    ServerLevel level = test.getLevel();
    BlockPos pos = test.absolutePos(new BlockPos(3, 1, 3));
    // двигатель смотрит вверх, а сигнал ему даёт блок красного камня снизу
    level.setBlockAndUpdate(pos, Cookbook.THRUSTER.defaultBlockState());
    level.setBlockAndUpdate(pos.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
    Construct ship = Construct.launch(level, pos);
    double[] before = {0};
    test.runAtTickTime(5, () -> before[0] = ship.velocity().y);
    test.runAtTickTime(15, () -> {
        double expected = (150_000 / ship.body().mass() - 9.81) * 0.5, gained = ship.velocity().y - before[0];
        ship.remove();
        // чуть меньше расчётного: тормозит воздух
        test.assertTrue(Math.abs(gained - expected) < 0.05,
                Component.literal("за полсекунды набрал " + gained + ", а должен " + expected));
        test.succeed();
    });
}
```

- Первые один-два тика новая конструкция стоит: движок ещё узнаёт, что вокруг.
- Убирайте за собой: `ship.remove()`. Соседние проверки идут рядом, в том же мире.
- `./gradlew runGameTest`, а как завести первую — [в документации Fabric](https://docs.fabricmc.net/develop/automatic-testing).
