# Чужой опыт: что берём и почему

Поиск от 2026-12-23 и 24. Код не копируется ниоткуда, берутся идеи. Прочитано целиком то, что помечено «целиком»; остальное — выдержки
из поиска, и перед реализацией источник надо открыть.

## Решатель

| Что | Источник | Что даёт нам | Решение |
|---|---|---|---|
| Спуск «тело за телом» с накоплением импульса (AVBD, SIGGRAPH 2025) | [страница статьи](https://graphics.cs.utah.edu/research/projects/avbd/), [открытая реализация](https://github.com/sbobyn/three-avbd/wiki) с тестом 50 000:1 | Большие кучи без общей матрицы | Накопление импульса уже есть (раунды нагрузки). Проверить на кучах против наших проходов по связям |
| Раскраска связей (Box2D v3) | [заметка автора](https://box2d.org/posts/2024/08/simd-matters/) | Связи одного цвета не делят тел: одна куча считается несколькими потоками без замков, порядок не меняется | Пока не нужно: матрица решает кучу целиком. Понадобится, если делить разложение между потоками |
| Подшаг по измеренной ошибке (CENIC, 2025) | [arXiv 2511.08771](https://arxiv.org/pdf/2511.08771v1) | Сейчас число подшагов — от скорости. По ошибке их было бы меньше в покое и больше при ударе | Проверить после куч |
| Запаздывающее трение (Irrotational Contact Fields) | [arXiv 2312.03908](https://arxiv.org/html/2312.03908v3) | Выпуклая задача без «скольжения на расстоянии» | У нас так же: сила прижатия берётся с прошлого решения и уточняется |
| Точное трение Кулона (Lodos-v2, 2026) | [arXiv 2611.08868](https://arxiv.org/pdf/2611.08868) | Сила прижатия и трение сразу, без повторов | Читать, если повторов перестанет хватать |
| Жёсткость от натяжения | [Hewlett, McGill](https://escholarship.mcgill.ca/downloads/fq978041d) | Цепь под тяжёлым грузом не раскачивается сама | Сделано: `Body::stiffen`. Полный тензор, без добавочного затухания |
| Задержка в дереве проводников (Элмор, 1948) | [Rubinstein, Penfield, Horowitz](https://caltechconf.library.caltech.edu/237), [почему это верхняя граница](https://typeset.io/pdf/the-elmore-delay-as-a-bound-for-rc-trees-with-generalized-4o8ughyulq.pdf), [Википедия](https://wikipedia.com/wiki/Elmore_delay) | Во сколько раз груз на цепи запаздывает против одной связи — без решения, за обход дерева | Сделано: `burden.rs`. Чтобы так считали физику тел, в поиске не встретилось |
| Сопряжённые невязки на противоречивых системах | [Lim, Liu, Roosta](https://arxiv.org/html/2401.11714v4), [диссертация Choi](https://web.stanford.edu/group/SOL/dissertations/sou-cheng-choi-thesis.pdf), [Macklin и др.](https://arxiv.org/pdf/1907.04587.pdf) | Невязка только убывает, даже когда связи требуют невозможного | Сделано: `bear` в `newton.rs` |
| Прямые и двойственные решатели на тяжёлом поверх лёгкого | [обзор из поиска](https://arxiv.org/pdf/2504.19771), [ADMM с растущим штрафом](https://arxiv.org/pdf/2405.17020), [варианты дополненного лагранжиана](https://arxiv.org/pdf/2502.16898) | В выдержках: стопка 4096 : 1 стоит за 20 повторов у прямых и не стоит за 500 у двойственных | Подтверждает наш выбор: неизвестные — скорости тел. Подстраивать штраф на ходу пробовали: режимы сбиваются |
| Выпуклая задача касаний (SAP, Drake) | [arXiv 2110.10107](https://arxiv.org/pdf/2110.10107) | Та же постановка с одной матрицей на догадку | Постановка близкая, решение своё |
| Активные множества для трения Кулона | [Hüeber, Stadler, Wohlmuth](https://cims.nyu.edu/~stadler/papers/friction3d.pdf) | Режим связи решается по силе с её же уступкой | Так и устроена догадка |
| Правка множителя вместо нового разложения | [блочный поворот, Lefebvre](https://espace.etsmtl.ca/2697/7/LEFEBVRE_Nicolas-web.pdf) | Одна связь сменила режим — матрица правится, а не раскладывается | Не взяли: за догадку их меняются десятки. Вернуться, если останутся догадки с одной-двумя |

## Большие кучи

| Что | Источник | Что взяли |
|---|---|---|
| Проходы с разгоном | [негладкие сопряжённые градиенты, Silcowitz, Niebe, Erleben, 2010](https://erleben.github.io/pubs/2010/silcowitz.ea10d/silcowitz.ea10d.pdf) | Между проходами ответ сдвигается туда, куда вели прошлые. Нагрузка доходит до низа вдвое-втрое быстрее |
| Проходы вперемежку с точным шагом | [те же авторы](https://www.scitepress.org/Papers/2010/28307/28307.pdf) | Какие связи держат, находят проходы, а нагрузку на них — одно точное решение |
| Тёплый старт | [сыпучее](https://arxiv.org/pdf/1509.04042) | Недоделанное одним подшагом доделывает следующий |
| Тяжёлое на лёгком | [разбиение по разнице масс](https://diglib7.eg.org/bitstream/handle/10.2312/egs20221036/073-076.pdf), [ADMM и разница масс](https://arxiv.org/pdf/2405.17020), [петли](https://arxiv.org/pdf/2504.19771), [дробление масс](https://dx.doi.org/10.1145/2185520.2185601), [спор в OimoPhysics](https://github.com/saharan/OimoPhysics/issues/60) | Простые проходы здесь не помогают никому. У нас такую кучу узнаёт оценка нагрузки и отдаёт точным шагам |
| Связь, которая не уступает | [SAP](https://arxiv.org/pdf/2110.10107), [Lodos-v2](https://arxiv.org/pdf/2611.08868), [сравнение моделей касания](https://arxiv.org/pdf/2304.06372) | Предел трения берётся по силе прижатия из того же прохода |
| Ньютон с сопряжёнными градиентами | [2407.00046](https://arxiv.org/html/2407.00046v1), [IPC-PNCG](https://arxiv.org/pdf/2604.19892), [MERL](https://shadow.merl.com/publications/docs/TR2018-120.pdf), [QPALM](https://arxiv.org/pdf/1911.02934), [негладкий Ньютон](https://arxiv.org/pdf/1907.04587.pdf) | Проверено и отброшено: при массах, разнящихся в сто раз, не сходится за разумное число шагов |
| Одна связь за раз, большими пачками | [SIMD в Box2D](https://box2d.org/posts/2024/08/simd-matters/), [Box2D 3.0](https://box2d.org/posts/2024/08/releasing-box2d-3.0), [SIMD для столкновений](https://box2d.org/posts/2026/07/simd-for-collision/), [Solver2D](https://box2d.org/posts/2024/02/solver2d/), [AVBD](https://graphics.cs.utah.edu/research/projects/avbd/Augmented_VBD-SIGGRAPH25_RTL.pdf), [тела с аффинной формой](https://arxiv.org/pdf/2609.02675) | Опоры обходятся слоями, где все тела разные. По четыре сразу пробовали, см. ниже: проходить мимо холостых не хуже и проще |
| Касания, которые можно не искать заново | [Box3D](https://github.com/erincatto/box3d), [его описание](https://box2d.org/documentation3d/group__collision.html) | В очереди: между подшагами тело почти не сдвинулось |
| Когда пора спать | [Roblox](https://about.roblox.com/newsroom/2020/07/roblox-physics-building-better-sleep-system), [их же пороги](https://create.roblox.com/docs/physics/sleep-system) | У них — по истории места, у нас — по скорости и по силам, которые остались |
| Трение качения | [Box2D 3.1](https://box2d.org/posts/2025/04/box2d-3.1), [PhysX](https://forums.developer.nvidia.com/t/torsion-friction-and-rolling-friction-physx-backend/192764) | Ящик на двух углах перестаёт качаться |

Патенты рядом, их формул не брать: US 11170143, US 9613449, US 7079145, US 10614257, US 11210833.

## Сон больших куч

Почти все движки усыпляют остров целиком, и одно дрожащее тело не даёт спать всем: так у [Box2D](https://box2d.org/posts/2023/10/simulation-islands/),
[Rapier](https://rapier.rs/docs/user_guides/rust/rigid_body_sleeping/), [DigitalRune](https://digitalrune.github.io/DigitalRune-Documentation/html/059ddf90-e473-470c-a59c-ee26feff7d12.htm),
[Unity](https://docs.unity.com/en-us/engine/6000.3/manual/physics-section/physics-overview/physics-optimization/cpu/rigidbody-sleeping),
[Genesis](https://genesis-world.readthedocs.io/en/latest/user_guide/theory/hibernation.html).

| Что | Источник | Что взяли |
|---|---|---|
| Спать по одному | [Roblox, 2025](https://devforum.roblox.com/t/improved-sleep-system-enhancing-accuracy-consistency-and-performance/3587885) | Соседей будит только заметная сила. У них порог один на всех, у нас — доля того, что ещё примут опоры |
| Слить покоящиеся в одно тело | [Coevoet, Benchekroun, Kry, 2020](https://eulaliecoevoet.github.io/AdaptiveMerging) | Как чувствовать, что силы внутри слитого переменились: сравнивать с теми, при которых слили. Сливать не стали: блоки ломаются поштучно |
| Удар по слоям снизу вверх | [Guendelman и др., 2003](https://graphics.stanford.edu/papers/rigid_bodies-sig03) | Засыпают тоже снизу вверх: каждому нужно на чём лежать |
| Когда груда стоит | [неуравновешенная сила](https://ideas.repec.org/a/eee/phsmap/v668y2025ics0378437125002560.html), [физика груды](https://arxiv.org/pdf/2405.10958), [трение почти на пределе](https://arxiv.org/pdf/cond-mat/0506497), [арки](https://arxiv.org/pdf/1110.4793) | Силы в груде идут арками, и много трения занято почти целиком: сколько опора ещё примет, меряется незанятым трением |

Готового способа «спать по одному, а будить по доле силы опор» поиск не нашёл. Малая куча у нас спит целиком, как у всех.

## Сравнение движков

| Что | Источник | Что взяли |
|---|---|---|
| Честный замер | [SimBenchmark](https://leggedrobotics.github.io/SimBenchmark), [Erez и др., 2015](https://homes.cs.washington.edu/%7Etodorov/papers/ErezICRA15.pdf), [задачи с точным ответом](https://arxiv.org/pdf/2603.14634v1), [GAUGE](https://arxiv.org/pdf/2608.05948), [четыре движка в Godot](https://godot.rapier.rs/blog/v0-35-0) | Скорость без точности ничего не значит: рядом с миллисекундами всегда стоит, на сколько разъехалась башня и вошла ли плита в пол |
| Быстрые тела у Rapier | [CCD](https://rapier.rs/docs/user_guides/rust/rigid_body_ccd/), [список изменений](https://github.com/dimforge/rapier/blob/master/CHANGELOG.md) | Проверять стрельбой по стене |

Условия и итоги — в [bench/README.md](../bench/README.md).

## Потоки

- Группы независимы — считаются одновременно (`pool.rs`). Так же устроены острова в
  [Jolt](https://jrouwe.github.io/JoltPhysics).
- Jolt предупреждает: порядок тел из потоков случаен. У нас группы собираются обратно в исходном порядке, биты одинаковы при
  любом числе потоков (`tests/piles.rs`).
- **Одна куча на много потоков.** Обычный путь — раскраска: связи одного цвета не делят тел
  ([Box2D 3](https://box2d.org/posts/2024/08/simd-matters/), [разбор](https://dev.to/wrencalloway/the-interesting-part-of-box2d-v3-isnt-the-cache-its-the-graph-coloring-10o2),
  [Vivace](https://history.siggraph.org/?p=210613), [раскраска для Гаусса — Зейделя](https://erkaman.github.io/posts/gauss_seidel_graph_coloring.html)).
  [Jolt](https://ayinzhang.github.io/en/2026/01/17/2026-1-17-Godot%20Jolt%20Parallel%20Comparison) делит большой остров на части. Взяли деление
  [по месту](https://arxiv.org/pdf/2403.17261): соседи считаются одним потоком, и данные не бегают между ядрами. Порядок швов выбран заранее,
  поэтому ответ не зависит от числа потоков, как и [у Box2D](https://box2d.org/posts/2024/08/determinism/).
- **Ждать, не засыпая, — только внутри кучи.** Проход по ней длится десятки микросекунд, столько же стоит разбудить поток. Так же поступает
  [llama.cpp](https://app.semanticdiff.com/gh/ngxson/llama.cpp/commit/74d4f5b041ad837153b0e90fc864b8290e01d8d5): сначала опрос, потом сон.
  Старое [исследование ожиданий](https://www.cs.princeton.edu/research/techreps/24) (Karlin и др., 1991) говорит то же: лучше всего смешанный способ, а
  сколько крутиться — подбирать по делу. Между работами ждать не стоит вовсе: у движка Amethyst помощники, которым нечего делать,
  [съедали 15–25 % процессора](https://github.com/rayon-rs/rayon/issues/576). У нас замер показал то же, и теперь такие засыпают сразу.

## Вода и воздух

| Что | Источник | Что берём |
|---|---|---|
| Тело сдвигает и воду: добавка к инерции по граням | [Going with the Flow](https://www.yousufsoliman.com/projects/download/GoingWithTheFlow.pdf) (целиком), [Weißmann, Pinkall](https://history.siggraph.org/?p=110583) | Присоединённая масса — сумма по граням, глубина увлечения — из средней кривизны. У шара и цилиндра выходит точно, у куба 0,64 против 0,64–0,67 |
| Импульс увлечённой воды | там же | Хранится у тела в осях мира. Из него сами выходят удар о воду и момент, который ставит длинное тело поперёк потока |
| Давление через отрыв потока, 2026 | [Rigid Body Dynamics in Ambient Fluids](https://arxiv.org/html/2601.13971v1) (целиком) | Не берём: у куба, который идёт гранью вперёд, сопротивление выходит нулевым |
| Точная плавучесть многогранника | [Fábián и др., EG 2025](https://diglib.eg.org/bitstreams/b25beed6-6035-4574-921d-f7c40b88c168/download) (целиком) | Идея «точно, а не по точкам». У блоков проще: столбики, срезанные плоскостью воды |
| Жёсткость ватерлинии | [Ansys Aqwa](https://ansyshelp.ansys.com/public/views/secured/corp/v252/en/aqwa_thy/aqwathy_hydro_stiffness.html) | Площадь и моменты среза: ими сила уточняется, пока тело почти не сдвинулось |
| Затопление отсеков | [обзор](https://www.mdpi.com/2077-1312/12/8/1367), [2024](https://mdpi.com/2077-1312/12/2/251), [ISP](https://content.iospress.com/articles/international-shipbuilding-progress/isp032) | Приток по Бернулли с расходом 0,6. Сжатие воздуха важно лишь в герметичных отсеках — пока не делаем |
| Удар о воду | [фон Карман, обзор](https://arxiv.org/html/2403.13262v1), [NAP](https://www.nationalacademies.org/read/5870/chapter/29) | Импульс сохраняется, а воды увлекается всё больше: торможение получается само |
| Нормали у ступенчатой поверхности | [JMIV 2020](https://perso.liris.cnrs.fr/troussil/static/file/2020JMIV.pdf), [2008](https://link.springer.com/chapter/10.1007/978-3-540-79126-3_26) | Наклон ступени — по длинам соседних полос |
| Поворот длинного тела поперёк потока | [лекции MIT](https://ocw.tau.edu.ng/courses/mechanical-engineering/2-154-maneuvering-and-control-of-surface-and-underwater-vehicles-13-49-fall-2004/lecture-notes/lec9.pdf) | Проверка: момент Мунка должен выйти сам |

**Затухание качки.** Готовой формулы в найденных текстах не оказалось, выведена сама. По соотношению Хаскинда волна, которую
рождает качающееся тело, выражается через силу, с которой такая же волна качает его. Для длинной коробки шириной `B` с осадкой `T`
и волны с числом `k = ω²/g` доля критического затухания равна `2·sin²(kB/2)·e^(−2kT)/(kB)`. Для куба, баржи 8×12 и судна 20×10
это 0,16–0,20, для коротких тел около 0,1. Поэтому постоянна доля, 0,15, а не время.

Среда входит в саму инерцию тела, а не отдельными строками решателя: масса, увлечённая вода и сопротивление — одна матрица 6×6.
Касания и шарниры поэтому сразу чувствуют воду, а лёгкий корпус в ней не дрожит. Патентов по воде не искали.

Опыт лодок Just Cause 3: [часть 1](https://gamedeveloper.com/programming/water-interaction-model-for-boats-in-video-games),
[часть 2](https://www.gamedeveloper.com/programming/water-interaction-model-for-boats-in-video-games-part-2).

- Точка приложения силы Архимеда должна быть верной: иначе лодка кренится и на ровной воде. У блоков объём под водой и его центр
  считаются точно.
- Одной плавучести мало: лодка качается как на пружине. Нужны вязкое сопротивление, сопротивление давления и удар о воду.
- Присоединённую массу воды они не сделали и жалели. Для лёгких корпусов она как раз убирает дрожь.
- Сопротивление зависит от скорости, поэтому считается неявно.

## Существа на движущихся палубах

| Что | Источник | Что берём |
|---|---|---|
| Время касания коробок, идущих с постоянной скоростью | [Eberly, разделяющие оси](https://www.cse.iitk.ac.in/users/amit/courses/RMP/presentations/dslamba/presentation/dynacoll.pdf), [Gottschalk 1996](https://www.cs.cornell.edu/courses/cs667/2005sp/readings/gottschalk96.pdf) | 15 осей, вдоль каждой — когда сойдутся и когда разойдутся. Касание — самое позднее из «сошлись» |
| Ступенька внутри самого хода | [Improved-KCC](https://github.com/DinkeyKing/Improved-KCC) | Ступень пробуется, только когда ход упёрся, и принимается, если ушли дальше |
| Место на платформе | [Unity](https://docs.unity3d.com/Packages/com.unity.charactercontroller@1.0/manual/moving-platforms.html) | Помнить точку в координатах платформы, а не прибавлять её скорость |
| Соскальзывание с вращающейся платформы | [Godot](https://forum.godotengine.org/t/rotating-characterbody3d-on-rotating-platform-how/136346) | Скорость в точке за тик уводит по касательной наружу. Прежнее место в новой позе не уводит |
| Персонаж не тело, а запрос к миру | [Jolt CharacterVirtual](https://jrouwe.github.io/JoltPhysics/class_character_virtual.html), [список правок](https://raw.githubusercontent.com/jrouwe/JoltPhysics/master/Docs/ReleaseNotes.md) | Так же. Отдельное тело в решателе дрожит и спорит с движением игры |
| Игрок и корабль по сети | [Space Engineers, GDC 2023](https://gdcvault.com/play/1028839/Online-Game-Technology-Summit-Predicted) | На корабле положение считать относительно корабля. Прочитана только аннотация |

**Коробка существа на накренённой палубе.** Обычно она не поворачивается никогда: [Valve](https://developer.valvesoftware.com/wiki/OBB),
[PhysX](https://nvidia-omniverse.github.io/PhysX/physx/5.4.0/docs/CharacterControllers.html). Quake держит её вдоль осей движущейся модели:
на вращающихся дверях это работает, на наклонном полу — нет ([раз](https://forums.insideqc.com/viewtopic.php?p=9527),
[два](https://icculus.org/pipermail/quake3/2006-August/001284.html)). Ход существ по кораблям в Minecraft пишут каждый по-своему
([пример](https://www.planetminecraft.com/blog/ships-mod-custom-collision/)).

У нас третий способ, готового описания его не нашлось: внизу куб, который стоит на одном месте, как палубу ни крени, а остальное тело
вытянуто вдоль той оси корабля, что ближе всех к вертикали. Коробка прямая в осях решётки, поэтому проёмы впору при любом крене, а касание
двух прямых коробок в восемь раз дешевле, чем повёрнутых.

## Путь мобов по палубе

- **Сетка пути живёт в осях корабля**, а не мира. Sea of Thieves держит для этого неподвижную копию корабля: [раз](https://forums.unrealengine.com/t/pathfinding-in-moving-ship-navmesh/668475),
  [два](https://forums.unrealengine.com/t/ai-navigation-on-a-moving-platform-e-g-ship-deck/117156), [три](https://forums.unrealengine.com/t/pathfinding-on-a-moving-object-local-space-pathfinding/302618),
  [Unity](https://discussions.unity.com/t/dynamically-translating-rotating-a-navmesh-surface-navmesh-agent/662660). У нас копия уже есть — двор: поиск пути самой игры идёт по нему как по обычным блокам.
- Дальше обычно не идут: [путь только внутри одной конструкции](https://www.curseforge.com/minecraft/mc-mods/sable-mob-paths), [мобы встают, когда сетка негодна](https://support.keenswh.com/spaceengineers/pc/topic/58706-npc-bug-bots-stand-still-because-they-get-an-unusable-navmesh-2-different-causes-full-analysis).
  У нас путь переходит с корабля на берег, на соседний корабль и обратно: клетки у края продолжаются блоками мира.

## Память о переехавших блоках

Поиск от 2026-12-23. Беда известна, но каждый раз решается только для кровати игрока.

- Место на корабле хранят как «какой корабль и где на нём»: [Valheim](https://thunderstore.io/c/valheim/p/Viking_Aquatic_Longship_Hazard_Emergency_Intervention_Mission/ValheimRaftBedFix/), [поезда Create](https://metamods.net/en/mods/sleepable-create),
  [выход из игры на корабле](https://modrinth.com/mod/valkyrien-relogs), [блок-якорь вместо кровати](https://www.curseforge.com/minecraft/mc-mods/create-sable-spawn-platform-anchor). У нас двор даёт это сам: клетка двора и есть «корабль и место на нём».
- Жители теряют кровать и работу и в самой игре, стоит увезти их подальше: [MC-235097](https://bugs-legacy.mojang.com/browse/MC-235097), [MC-187649](https://bugs-legacy.mojang.com/browse/MC-187649), [MC-252824](https://bugs-legacy.mojang.com/browse/MC-252824).
  Модов, которые чинят это на кораблях, не нашлось, как и компаса, который ведёт к кораблю.
- Решение своё: переезд блоков сообщается всем, кто их помнит, а для отсутствующих остаётся след (`Trail`) — как переадресация писем.

## Колёса

- Шина «щётка»: на малой скорости ведёт себя как пружина, на большой — срывается в скольжение
  ([о шинах BeamNG](https://beamng.com/game/news/blog/a-look-at-tire-development-in-beamng-part-2)).
- Наши строки трения на стоянке уже держат точно, без пружин. Длина разгона деформации нужна только для скольжения вбок.

## Верёвки

- Длинная верёвка из многих звеньев дорога и при большом грузе тянется, как резина: [XPBD и большая разница масс](https://arxiv.org/pdf/2403.06321).
  У нас вся верёвка — одна связь, а путь её — нить наименьшей длины, как
  [сухожилие в MuJoCo](https://mujoco.readthedocs.io/en/stable/computation/index.html). Отличие: препятствия не назначаются заранее, это любые блоки.
- [Верёвка Uncharted 4 и The Last of Us 2](https://gdcvault.com/play/1027351/Rope-Simulation-in-Uncharted-4), [о ней же](https://screenrant.com/uncharted-4-last-us-2-tlou-rope-physics/):
  натянутая часть считается отдельно от провисшей. Мы делаем так же: движок ведёт натянутую, провисание рисует клиент.
- Точные решения для нерастяжимой верёвки: [Projective Dynamics](https://arxiv.org/pdf/2202.09714), [привязь в 3D](https://par.nsf.gov/servlets/purl/10594529),
  [поворотная жёсткость натянутой связи](https://www.cs.mcgill.ca/~kry/pubs/eg17/eg17.pdf) — отсюда строки поперёк каната.
- Упругая связь без перехода к штрафам: [COMSOL о штрафах и множителях](https://www.comsol.com/blogs/methods-for-dealing-with-numerical-issues-in-constraint-enforcement),
  [податливые связи, Toyota](https://ar5iv.labs.arxiv.org/html/1905.10828).
- Прочность и растяжение: [манильский канат](https://www.engineeringtoolbox.com/manila-rope-strength-d_1512.html),
  [10–12 % у разрыва](https://www.mscdirect.com/basicsof/fibrous-rope); [трение на барабане лебёдки](https://carleton.ca/mdl/wp-content/uploads/Westin_and_Irani_CCTA2020.pdf).
- Чего не хватает игрокам в Create Aeronautics, видно по дополнениям: [бросаемое крепление](https://www.curseforge.com/minecraft/mc-mods/create-aeronautics-throwable-rope-connector),
  [слабина](https://www.curseforge.com/minecraft/mc-mods/create-aeronautics-rope-extension), [крюки](https://www.curseforge.com/minecraft/mc-mods/create-grappling-hooks),
  [буксир](https://modrinth.com/mod/create-towed).
- Рисование кручёных прядей на гладком цилиндре: [VMV 2022](https://diglib7.eg.org/bitstream/handle/10.2312/vmv20221213/135-143.pdf),
  [ткань до волокна](https://people.csail.mit.edu/kuiwu/RTFR/rtfr.pdf), [модель по прядям](https://arxiv.org/html/2401.12724v2),
  [пряди на лету](https://sites.cs.ucsb.edu/~lingqi/publications/paper_cvm24yarn.pdf).
- Далёкая верёвка тоньше точки экрана мерцает: [толщину держат в одну точку, а остальное отдают прозрачности](https://www.humus.name/Articles/Persson_GraphicsGemsForGames.pdf).
- Провисание на клиенте: [Верле](https://hugonyberg.github.io/RopePhysics.html), предел растяжения сразу до крепления —
  [Long Range Attachments](https://matthias-research.github.io/pages/publications/sca2012cloth.pdf) и
  [Constraints](https://matthias-research.github.io/pages/publications/LongRangeConstraintsSCA.pdf).
- Соседи: [Create: Towed](https://modrinth.com/project/create-towed), [Create: Tow & Haul](https://modrinth.com/mod/create-tow-haul).
- **Как она провисает у игрока.** Цепочку звеньев решает прямая прогонка, а не десятки поправок: матрица цепочки трёхдиагональна
  ([Stanford CS348C](https://graphics.stanford.edu/courses/cs348c-17-fall/PA2_Constraints2017/index.html),
  [прямые прутья](https://animation.rwth-aachen.de/publication/0557/), [хирургическая нить](https://www.ncbi.nlm.nih.gov/pmc/articles/PMC6015127/)).
  Мелкие шаги с одним-двумя решениями вышли ровнее, чем один большой со сложным. Чего бояться: [дрожь](https://bugnet.io/blog/how-to-fix-rope-or-chain-physics-jitter),
  [узлы подпрыгивают на полу](https://sbox.game/duccsoft/rope_sim/news); отсюда трение прядей и сон. Дальние привязки к узлу
  ([US 9070220](https://patents.google.com/patent/US9070220)) запатентованы, и их здесь нет.
- **Голос верёвки** (отложен, ветка `rope-sound`). Волокна рвутся по степенному закону, и перед самым обрывом громких тресков всё больше:
  [5/2 → 3/2](https://arxiv.org/pdf/0801.4701). Скрип — [«прилип — сорвался»](https://www.cs.ubc.ca/~kvdoel/jass/creaking/creaking.html): чем сильнее прижим,
  тем реже срывы. Трещит только нагруженная сильнее прежнего ([эффект Кайзера](https://adime.ugr.es/wp-content/uploads/2020/12/2012_JAE_OnoReview.pdf)). Прямых замеров на
  канатах не нашлось: перенос по сходству.
- **Патенты.** Поиск показал патенты на «cable joint» ([US 11068626](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11068626),
  [US 11487919](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11487919), US 11853659) и на вариант жёсткости от натяжения с
  подбираемым затуханием ([US 10713400](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/10713400)). Их формулы не
  брать. Прежде чем продавать мод, спросить юриста: здесь юридической проверки не было.

## Блоки

- Ложные удары о внутренние швы — известная беда движков на треугольниках и кубах. У нас швов нет по построению: контакт дают
  только открытые углы и рёбра.

## Мост к Java

| Что | Источник | Решение |
|---|---|---|
| Цена вызова | [замеры JNI в RocksDB](https://rocksdb.org/blog/2023/11/06/java-jni-benchmarks.html), [там же про FFM](https://rocksdb.org/blog/2024/02/20/foreign-function-interface.html) | Дорог сам переход, а не байты. Один вызов на тик, данные — в прямом буфере |
| FFM вместо JNI | [JEP 442](https://openjdk.org/jeps/442), [JEP 454](https://openjdk.org/jeps/454) | В Java 21 это предпросмотр, у игроков пришлось бы менять ключи запуска. Пока JNI из четырёх функций; движок отдаёт таблицу C, поэтому перейти на FFM можно без переделки |
| Замена библиотеки на ходу | [Kampffrosch](https://kampffrosch94.github.io/posts/hotreloading_rust/), [Red Dinosaur](https://red-dinosaur.squarespace.com/articles/2022/hot-reloading-rust), [fasterthanlime](https://fasterthanli.me/articles/so-you-want-to-live-reload-rust) | Наружу одна функция. Копия под новым именем: Windows держит открытый файл. Перед выгрузкой останавливаются все потоки и снимается обработчик паники |
| Поля и порядок в памяти меняются между сборками | [rust 91979](https://github.com/rust-lang/rust/issues/91979), [rust 88737](https://github.com/rust-lang/rust/issues/88737) | Память старой библиотеки новой не передаётся: только снимок байтами и отпечаток протокола |

## Запись и повтор

[Box2D: запись и повтор](https://box2d.org/posts/2026/06/replay/) и
[её описание](https://box2d.org/documentation3d/recording.html), прочитаны целиком. Берём то же устройство: снимок, затем все
вызовы подряд, после каждого шага — хэш поз. Повтор показывает первый разошедшийся шаг. У нас запись кольцевая: хранятся последние
два куска, поэтому она может идти всегда.

## Конструкции по сети

[Сжатие снимков](https://www.gafferongames.com/post/snapshot_compression/): поворот — три меньшие части кватерниона, положение —
разница с прошлым. Нам пока хватает того, что спящее тело не посылает ничего.

## Обхват тел и отбор пар (AABB)

| Что | Источник | Что взяли |
|---|---|---|
| Прямая коробка повёрнутого тела раздувается | [Gottschalk 1996](https://www.cs.cornell.edu/courses/cs667/2005sp/readings/gottschalk96.pdf), [обзор, Miami](https://www.cs.miami.edu/home/harald/papers/jgt_cab.pdf), [лекции UCSD](https://cseweb.ucsd.edu/classes/sp19/cse291-d/Files/CSE291_13_CollisionDetection.pdf), [Утрехт](https://perso.liris.cnrs.fr/nicolas.pronost/UUCourses/GamePhysics/lectures/lecture%206%20Collision%20Detection.pdf) | Пары и клетки отбираются по осям самого тела: 6 осей из 15 дают почти всё, остальные 9 стоят дороже, чем экономят |
| Проверка по разделяющим осям | [Game Physics Cookbook](https://www.oreilly.com/library/view/game-physics-cookbook/9781787123663/ch09s07.html), [обсуждение](https://www.gamedev.net/forums/topic/388800-obb-and-sat-question/?page=0), [сравнение на GPU](https://pos.sissa.it/264/010/pdf) | Она же — у следа корабля на карте мира: 5 осей (`construct/Shadow`) |
| Сортировка вдоль оси | [Bullet, статья](https://mathweb.ucsd.edu/~sbuss/ResearchWeb/EnhancedSweepPrune/SAP_paper_online.pdf), [обзор](https://en.wikipedia.org/wiki/Sweep_and_prune), [форум Bullet](https://pybullet.org/Bullet/phpBB3/viewtopic.php?p=23672) | Не берём: тела и так лежат в секциях рельефа |

## Материалы

Плотность, трение и прочность — из справочников, затем приведены к блоку. Дерево:
[плотность](https://engineeringtoolbox.com/wood-density-d_40.html), [прочность](https://www.engineeringtoolbox.com/timber-mechanical-properties-d_1789.html),
[MISUMI](https://us.misumi-ec.com/blog/density-of-wood/), [таблица](https://woodbin.com/ref/wood-strength-table/),
[обзор](https://pmc.ncbi.nlm.nih.gov/articles/PMC4233722/table/RSIF20140321TB2). Грунты и камень:
[Penn State](https://sites.psu.edu/tzhu/files/2016/10/Some-Useful-Numbers-1g1rkuu.pdf), [Фрайберг](https://tu-freiberg.de/sites/default/files/2023-11/56%20Useful%20Numbers%20for%20Geotechnical%20Engineers%206.pdf),
[породы](https://www.ebsco.com/research-starters/geology/physical-properties-rocks), [AusIMM](https://www.ausimm.com/globalassets/insights-and-resources/minerals-processing-toolbox/rockprop-1.pdf),
[сталь](https://hypertextbook.com/facts/2005/steel.shtml). Трение: [таблица](https://engineeringtoolbox.com/friction-coefficients-d_778.html),
[ещё](https://engineersedge.com/coeffients_of_friction.htm), [MISUMI](https://us.misumi-ec.com/blog/coefficient-of-friction/),
[Scribd](https://www.scribd.com/document/521459921/Friction-Coefficients).

Опыт других модов: [масса копикатов](https://www.curseforge.com/minecraft/data-packs/valkyrien-skies-copycat-mass-fix),
[масса для TFC](https://www.curseforge.com/minecraft/mc-mods/valkyrien-skies-tfc-compatibility-mass-adjusted) — массу чужих блоков
приходится чинить датапаками. Поэтому неизвестный блок узнаётся по приметам (звук шагов, инструмент), а не получает «массу по
умолчанию».

## Липкость

[Модель прилипания при касании](https://arxiv.org/html/2304.06372v3), [касание на 6 степенях свободы](https://www.cs.mcgill.ca/~kry/pubs/6d/6dContact.pdf),
[адгезия](https://arxiv.org/pdf/2511.22719), [обзор](https://arxiv.org/pdf/1305.0781), [что такое липкость ленты](https://www.tesa.com/en-us/about-tesa/press-insights/stories/educate-applicate-let-s-talk-tack.html).
Взяли главное: держит не сила, а давление отрыва, кПа, умноженное на площадь касания. Смола 10 кПа, ил 2.

Мёд обязан цепляться за блоки сам (просьба Log, 26.12.2026), а настоящий таких весов не держит. Поэтому сила его — из правила игры: поршень
тащит на мёде дюжину блоков. Дюжина железных — 94 тонны, на блок площади это 930 кПа, с запасом 1200. Грань мёда утоплена на 1/16, поэтому
расстояние считается от картинки блока, а не от его формы.

## Разрушение

| Что | Источник | Что взяли |
|---|---|---|
| Энергия пробивания | [Recht, Ipson](https://scilit.net/publications/79294611cbc0df47771d308ca1a3958e), [отчёт DTIC](https://apps.dtic.mil/sti/pdfs/AD0851948.pdf), [обзор](https://arxiv.org/pdf/2207.11314), [ещё](https://arxiv.org/pdf/1911.11572), [LAJSS](https://www.lajss.org/index.php/LAJSS/article/download/239/210) | Блок ломает энергия, а не сила: пробив, тело летит дальше с остатком. Прочность — кДж на блок |
| Поломка внутри шага | [Cracking Destruction](https://gamedeveloper.com/programming/cracking-destruction), [Li 2018](https://cal.cs.umbc.edu/Papers/Li-2018-ERB/), [текст](https://users.cs.utah.edu/~benjones/LiERBF2018.pdf), [gizmo-physics](https://docs.rs/crate/gizmo-physics/0.1.2/source/src/destruction.rs) | Подшаг повторяется без сломанного блока, поэтому тело не отскакивает от того, чего уже нет |
| Опора не по всей площади | [SkyCiv](https://skyciv.com/docs/skyciv-foundation/isolated-footings/footing-subject-in-eccentricity/), [FHWA](https://rosap.ntl.bts.gov/view/dot/59858/dot_59858_DS1.pdf), [J-STAGE](https://www.jstage.jst.go.jp/article/sandf1972/29/3/29_3_83/_article/-char/en) | Удар делится по настоящему пятну касания, а не поровну |
| Готовые системы | [NVIDIA Blast](https://docs.nvidia.com/gameworks/content/gameworkslibrary/blast/blast.htm), [Omniverse](https://docs-prod.omniverse.nvidia.com/extensions/latest/ext_blast.html), [обзор 2023](https://riordan-dc.github.io/gamedevelopment/2023/03/17/Real-Time-Destruction.html), [диплом 2025](https://gradex.staffs.ac.uk/wp-content/uploads/2025/05/5301_Aiden-Knight-Dissertation-pdf.pdf), [Domaradzki](https://dspace5old.zcu.cz/bitstream/11025/29529/1/Domaradzki.pdf) | Готовые куски им нужны, потому что тело — сетка. У нас куски — блоки |
| Урон от удара в играх | [Source](https://developer.valvesoftware.com/wiki/Impact_Damage_Table), [Unreal](https://forums.unrealengine.com/t/vehicle-ragdoll-collision/295090.md), [Construct](https://www.construct.net/en/tutorials/using-physics-objects-momentum-to-assign-damage-298), [Unity](https://discussions.unity.com/t/damage-two-objects-based-on-their-relativ-speed-to-each-other/213582), [ещё](https://discussions.unity.com/t/damaging-a-car-depending-on-force-of-impact/37124), [Roblox](https://devforum.roblox.com/t/how-to-make-crash-physics/1875967), [ещё](https://discussions.unity.com/t/determining-speed-at-a-collision/419955) | Общая ошибка — мерить скорость после удара или суммировать повторные касания. У нас работу считает решатель |
| Предел обломков | [Fab](https://www.fab.com/listings/d34c2766-56b0-4cdb-bf41-4658a8742373), [Chaos](https://forums.unrealengine.com/t/ending-debris-physics-without-removing-the-debris-how-my-chaos-destruction-plugin-manages-fragment-lifecycle/2856012), [Bugnet](https://bugnet.io/blog/how-to-fix-destructible-environment-performance) | За тик — не больше 8 новых конструкций; куски до двух блоков рассыпаются вещами |

| Сопротивление толщи | Понселе: [NYU](https://wp.nyu.edu/hsr/modeling/geo-poncelet), [DRDO](https://publications.drdo.gov.in/ojs/index.php/dsj/article/download/17422/7763/69226), [APS](https://meetings-archive.aps.org/sccm/2017/l8/3/), [кратеры](https://arxiv.org/pdf/cond-mat/0503454), [зернистая среда](https://arxiv.org/pdf/2311.00898). Форрестол: [OSTI](https://www.osti.gov/servlets/purl/6721599), [FFI](https://www.ffi.no/en/publications-archive/prediction-of-concrete-penetration-using-forrestals-formula), [Sandia](https://www.sandia.gov/research/publications/details/penetration-into-limestone-targets-with-ogive-nose-steel-projectiles-1996-12-01/), [Young](https://digital.library.unt.edu/ark:/67531/metadc697639/m2/1/high_res_d/562498.pdf) | Сила — прочность плюс плотность на квадрат скорости. Второе слагаемое — обломки, которые надо сдвинуть; прочность в глубине в 7–20 раз больше, чем у пробки в стене |
| Куда деваются обломки | [взрыв в тесноте, Леобен](https://pureadmin.unileoben.ac.at/portal/files/1069693/Fragmentation_in_small_scale_confined_blasting.pdf) | Чем меньше открытых сторон, тем крепче: отсюда четыре бока у толщи |
| Эрозия: что открылось за сломанным | [LS-DYNA](https://lsdyna.ansys.com/eroding/), [Abaqus](https://ceae-server.colorado.edu/v2016/books/exa/ch02s01aex65.html), [Ansys, методы пробивания](https://lsdyna.ansys.com/wp-content/uploads/2025/12/SimulationMethods_Birner_Wainscott_Ziegenhagel_Ansys.pdf), [обломки летят сквозь плиту](https://innovationspace.ansys.com/forum/forums/topic/particle-going-through-target-plate) | Известная беда таких расчётов: внутренние грани не участвуют в касаниях, и тело проходит сквозь то, что открылось. Соседей сломанного проверяем сразу, а в конце подшага — всё, что оказалось внутри |
| Сколько держит грунт под тупым телом | [размер и пробитие гранита](https://www.ncbi.nlm.nih.gov/pmc/articles/PMC10179759/), [вдавливание в породу](https://link.springer.com/10.1007/s00603-021-02732-4), [несущая способность скалы](https://jack-up.citystgeorges.ac.uk/wp-content/uploads/2025/09/Jackup-2021-10.pdf) | Огромный куб уходит глубоко по делу: его давление больше, чем держит рыхлая земля, но меньше, чем держит толща камня |
| Сколько веса держит грунт | [нормы Массачусетса](https://regulations.justia.com/states/massachusetts/780-cmr/chapter-18/section-1806/subsection-1806-2), [BS 8004](https://environment.uwe.ac.uk/geocal/foundations/founbear.htm), [пробитие скалы](https://www.osti.gov/servlets/purl/5484226), [расширение полости](https://eprints.nottingham.ac.uk/42772/1/Thesis%20of%20Peizhi%20Zhuang%20%28201705%29.pdf), [устойчивость рельефа из блоков](https://gamedev.net/forums/topic/616895-need-input-on-a-terrain-34stability34-system) | Предельное давление втрое больше допустимого: грунт 1–2 МПа, скала 3–24. У нас земля 2,4, камень 16 |
| Обрушение одного за другим | [обзор моделей](https://arxiv.org/pdf/1509.02879), [Chaos](https://dev.epicgames.com/documentation/en-us/unreal-engine/destruction-overview) | Груз сломанного сразу ложится на соседей: каскад в одном подшаге |

Патент US 12616900 (разрушение) — формулы не брать.

## Вещи из большой ямы

- Перебор соседей у игры квадратичный. По замерам авторов, 4000 вещей — это 378 мс за тик, а с отдельным списком твёрдых — 7:
  [Lithium](https://modrinth.com/mod/lithium/version/HtiXknlD), [то же в Paper](https://ayakael.net/mirrors/papermc/src/commit/d454bbd5e198d0c6d4c773f55427a92197fbc435/Spigot-Server-Patches/0512-Implement-JellySquid-s-Entity-Collision-optimisation.patch).
  Взята мысль, код свой. Ещё: [Entity Collision Optimization](https://www.modpackindex.com/mod/214036/entity-collision-optimization), [Accelerated Recoiling](https://modrinth.com/mod/accelerated-recoiling).

## Граница мира

Держит в одну сторону, чтобы сжавшаяся граница никого не раздавила и не запустила. В [Chipmunk](https://chipmunk-physics.net/unityDocs/Tutorials/oneway.html)
и [Rapier](https://docs.rs/crate/rapier2d/0.7.1/source/src/pipeline/physics_hooks.rs) такую стену делают отказом от касания целиком: по его
нормали в первый миг или по стороне, где стоит всё тело. Кораблю, через который граница прошла посередине, это не подходит, поэтому у нас
решает каждый угол отдельно: держит стена только тот, что пришёл изнутри.

## Отбор касаний

| Что | Источник | Что взяли |
|---|---|---|
| Сколько касаний нужно | [Gregorius, GDC 2015](https://media.steampowered.com/apps/valve/2015/DirkGregorius_Contacts.pdf), [Catto, GDC 2007](https://box2d.org/files/ErinCatto_ContactManifolds_GDC2007.pdf), [AGX](https://www.algoryx.se/documentation/complete/agx/tags/agx-2.34.0.0/UserManual/source/contact_reduction.html), [Lloyd 2005](https://www.cs.ubc.ca/~lloyd/papers/icra2005.pdf) | Плоской грани хватает крайних точек. У них отбор на глаз, до четырёх; у нас — точная нижняя оболочка |
| Сокращение для множества точек | [2111.15318](https://arxiv.org/pdf/2111.15318), [2306.06675](https://arxiv.org/pdf/2306.06675), [2010.03170](https://arxiv.org/pdf/2010.03170), [2010.02291](https://arxiv.org/pdf/2010.02291.pdf), [1904.07723](https://arxiv.org/pdf/1904.07723), [2205.03532](https://arxiv.org/pdf/2205.03532) | Сближение по плоскости линейно, поэтому лишние ограничения находятся без решения задачи |

Патент US 12731315 (сокращение касаний кластерами с памятью между шагами) — ни кластеров, ни сохранения точек у нас нет.

## Касания от подшага к подшагу

| Что | Источник | Что взяли |
|---|---|---|
| Прежнее касание, если тела почти не сдвинулись | Box3D, 2026: [описание](https://box2d.org/documentation3d/group__collision.html), [contact.c](https://raw.githubusercontent.com/erincatto/box3d/main/src/contact.c), [physics_world.c](https://raw.githubusercontent.com/erincatto/box3d/main/src/physics_world.c) | Там касание не ищут заново, а правят один зазор, и ответ выходит чуть другим. Мы взяли условие «сдвиг и поворот меньше запаса», а касание считаем заново целиком: ответ тот же до бита |
| Касания раз за шаг, решение в подшагах | [Box2D 3](https://github.com/erincatto/box2d/blob/main/docs/migration.md), [решатели](https://box2d.org/posts/2024/02/solver2d/) | Дешевле, но место касания внутри шага стареет. Блоки с их рёбрами и углами этого не прощают: ищем в каждом подшаге |
| Список соседей с запасом | [кожа Верле](https://arxiv.org/pdf/2408.06556) | Сам приём: запас пути, счёт пройденного и пересборка, когда он вышел |
| Касания на видеокарте | [Genesis](https://genesis-world.readthedocs.io/en/v0.4.3/user_guide/advanced_topics/collision_contacts_forces.html) | Прежняя нормаль как подсказка. Нам не нужна: направлений у блоков всего 15 |

Ссылка на Box3D дала главное: и у них быстрые тела исключены, и допуск складывается из сдвига и поворота. Нового в механике нет, отличие — закон:
сито не вправе ответить иначе, чем полный поиск.

## Предел работы

| Что | Источник | Что взяли |
|---|---|---|
| Столкновения к сроку | [O'Sullivan, Dingliana](https://gv2.scss.tcd.ie/cosulliv/Pubs/grace.pdf), [ACM](https://gv2.scss.tcd.ie/cosulliv/Pubs/acmcollisions.pdf), [CASA 2009](https://cg.informatik.uni-freiburg.de/publications/2009_CASA_timecriticalCollisionHandling.pdf) | Замедлить крушение заметно меньше, чем огрубить его: точность не трогаем |
| Повторяемость | [lockstep](https://gafferongames.com/post/deterministic_lockstep/), [BeamNG](https://documentation.beamng.com/beamng_tech/deterministic_mode), [2611.12692](https://arxiv.org/pdf/2611.12692) | В проверках предел — в операциях. В игре — по часам, а места остановок записываются, и повтор точен |

## Трение и вращение

| Что | Источник | Что взяли |
|---|---|---|
| Почему тело клинит в яме | Дюпон [1992](https://www.bu.edu/biorobotics/publications/92_Icra_friction.pdf), [1993](https://www.bu.edu/biorobotics/publications/93_Csme_friction.pdf), [1998](https://www.bu.edu/biorobotics/publications/98_Icra_friction.pdf), [Balkcom](https://www.cs.dartmouth.edu/~rlab/publications/Balkcom2002d.pdf), [парадокс Пэнлеве](https://arxiv.org/pdf/1601.03545) | Жёсткое тело с трением может застрять под любой силой. Настоящая стена такого не держит: раздавленный блок крошится |
| Износ | [Рейе — Арчард](https://arxiv.org/pdf/2207.09561), [обзор 2021](https://link.springer.com/article/10.1007/s00603-021-02687-6) | Стёртое пропорционально работе трения; на крошку уходит вдесятеро больше, чем на скол |
| Точное вращение | [Buss](https://mathweb.ucsd.edu/~sbuss/ResearchWeb/accuraterotation/index.html), [Laskar](https://arxiv.org/pdf/1809.04546), [SPIRAL](https://arxiv.org/pdf/2311.04106), [Roblox](https://corp.roblox.com/newsroom/2020/12/motion-of-spinning-bodies) | Кувыркание без роста энергии на длинном шаге |

## Раскол

| Что | Источник | Что взяли |
|---|---|---|
| Поиск связных кусков по строкам | [двухпроходная разметка](https://cin.ufpe.br/~if751/projetos/artigos/A%20Run-Based%20Two-Scan%20Labeling%20Algorithm.pdf), [по отрезкам](https://iris.unimore.it/bitstream/11380/1247510/6/2021_IVPR_Fast_Run_Based_Connected_Components_Labeling_for_Bitonal_Images.pdf), [LSL3D](https://largo.lip6.fr/~lacas/Publications/BNBW22_LSL3D.pdf), [потоком](https://www.cs.unc.edu/~isenburg/papers/is-sccctvi-09.pdf), [Wu](https://www.osti.gov/servlets/purl/929013), [текст](https://sdm.lbl.gov/~kewu/ps/paa-final.pdf) | Отрезки по 16 бит склеиваются за один проход, соседние секции — через общие грани |
| Опыт игр | [Space Engineers: решётки](https://spaceengineerswiki.com/Grid), [их жалоба](https://support.keenswh.com/spaceengineers2/pc/topic/58163-grids-split-but-dont-merge), [VSplit](https://www.curseforge.com/minecraft/mc-mods/vsplit), [ещё](https://www.modpackindex.com/mod/89807/vsplit), [Valkyrien Skies](https://github.com/valkyrienskies/valkyrien-skies-2), [Teardown](https://discussions.unity.com/t/want-to-recreate-teardown-destructable-voxel-physics/828648), [Roblox](https://devforum.roblox.com/t/how-to-do-group-voxel-system/4110972), [бой в космосе](https://www.gamedeveloper.com/design/epic-space-combat-blasting-a-ship-in-half-), [Orbital Tactics](https://zhaop.itch.io/orbital-tactics/devlog/836112/ship-breakup-physics-v0014), [VS Collision Damage](https://www.curseforge.com/minecraft/mc-mods/vs-collision-damage), [обзор](https://link.springer.com/article/10.1007/s11042-022-13049-x) | Меньшая часть уезжает, большая остаётся прежней конструкцией: её имя, шарниры и игроки не меняются |
| Игрок на расколовшемся корабле | [SE2](https://support.keenswh.com/spaceengineers2/pc/topic/58900/vote/add/1), [рассинхрон](https://support.keenswh.com/spaceengineers/pc/topic/57110-very-long-grid-desync-in-multiplayer), [раскол при каждом перезапуске](https://support.keenswh.com/spaceengineers/multiplayer/topic/29904-server-keeps-splitting-on-each-reset), [обновление 1.187](https://www.moddb.com/news/space-engineers-update-1187-major-overhaul-of-multiplayer) | Кусок появляется у игрока сразу вместе с чанками, и до их прихода он стоит на прежнем |

## Сборка и посадка

| Что | Источник | Что взяли |
|---|---|---|
| Клей: конструкция — то, что склеено | [Create Aeronautics](https://www.curseforge.com/minecraft/mc-mods/create-aeronautics) ([ещё](https://modrinth.com/project/F8Ajb72C)), [Simulated](https://github.com/Creators-of-Aeronautics/Simulated-Project) | Клей — разметка для стапеля, а не единственный способ собрать корабль. Их сборщик захватывает лишнее, и для правки границ понадобились отдельные моды: [Papa](https://www.curseforge.com/minecraft/mc-mods/papa-portable-aeronautics-physics-assembler), [Glue Adjust](https://www.curseforge.com/minecraft/mc-mods/create-glue-adjust), [PhysicsKnife](https://www.curseforge.com/minecraft/mc-mods/create-aeronautics-physicsknife), [Easy Assembly](https://www.modpackindex.com/mod/200626/create-aeronautics-easy-assembly). Поэтому у нас заранее видно, что возьмёт стапель, и вся постройка обхватывается одним щелчком |
| Связное от штурвала | [Sails and Airships](https://modrinth.com/mod/sails-and-airships), [Eureka](https://modrinth.com/mod/eureka/changelog), [Davincis Vessels](https://www.9minecraft.net/uk/davincis-vessels-mod/wiki/), [Movecraft](https://dev.bukkit.org/projects/ships?page=39) | Связь по грани и ребру, запрет на природное, предел числа блоков; при стоянке — ближайшая сторона света |
| Список разрешённых блоков | [BlockShips](https://modrinth.com/plugin/blockships) | Не взяли: новые моды пришлось бы вписывать. Наоборот, перечислена только земля |
| Выделение в редакторах вокселей | [VOXL](https://william-saxton.github.io/VOXL-Editor/advanced.html), [Catharsis](https://catharsis-e4x.pages.dev/dev_tools/area_selection), [GeoDict](https://geodict-userguide.math2market.de/2026/gui_guisidebar_voxelselection.html) | Контур до подтверждения: игрок заранее видит, что уедет, в том числе под землёй |
| Одно ли это целое | [обсуждение](https://ehe.gamedev.net/forums/topic/714520-determine-if-two-voxels-are-in-the-same-assembly) | Обход вширь понемногу за тик |

Пружины для посадки не годятся: под весом останется промах `g/ω²`, при частоте 0,8 Гц — почти полблока. Мотор держит скорость, а вес берёт
на себя решатель, поэтому промах уходит по экспоненте.

## Волна сборки

- **Одна переменная времени на всех.** Задержка блока — от расстояния до сердца, поэтому процессору двигать нечего: [превращение картинки в воксели, Codrops](https://tympanus.net/codrops/2026/01/05/how-to-create-a-pixel-to-voxel-video-drop-effect-with-three-js-and-rapier/).
- **Опорная точка — в свободных байтах вершины.** Так движут листву и толпы: [Unreal](https://medium.com/realities-io/optimized-detail-animation-in-vertex-shader-for-mobile-in-ue4-e564c6029588), [Pivot Painter](https://dev.epicgames.com/documentation/unreal-engine/pivot-painter-tool-2.0-in-unreal-engine), [Houdini](https://www.sidefx.com/docs/houdini/nodes/out/labs--vertex_animation_textures-4.0.html).
  У вершины блока свободны старшие байты света: настоящий свет не больше 240.
- **Щелей не будет, если обе стороны считают сдвиг из одних и тех же данных**: [NVIDIA, 2012](https://developer.download.nvidia.com/assets/gamedev/files/gdc12/GDC12_DUDASH_MyTessellationHasCracks.pdf). Целая сетка подменяется разобранной в тот миг, когда они ещё
  совпадают: [three.js](https://discourse.threejs.org/t/smoothing-cracks-gaps-in-fractured-gltf/24769.md).
- **Без `discard`**: он выключает раннюю проверку глубины — [Android](https://developer.android.com/games/optimize/optimization-tips), [PowerVR](https://docs.imgtec.com/starter-guides/powervr-architecture/html/topics/rules/do-not-use-discard.html), [Mali](https://developer.arm.com/community/arm-community-blogs/b/mobile-graphics-and-gaming-blog/posts/hidden-surface-graphics-removal-methods-in-mali-gpus),
  [разбор](https://therealmjp.github.io/posts/to-earlyz-or-not-to-earlyz), [замер](https://github.com/buildaworldnet/IrrlichtBAW/wiki/Early-Fragment-Tests,-Hi-Z,-Depth,-Stencil-and-other-benchmarks). Лишнюю грань вершинный шейдер стягивает в точку.
- **Отдельный конвейер вместо ветки**: [Unity](https://docs.unity3d.com/2021.2/Documentation/Manual/shader-branching.html), [Impeller](https://flutter.googlesource.com/mirrors/engine/+/HEAD/impeller/docs/shader_optimization.md), [замер, 1–4 %](https://gamedev.net/forums/topic/649458-shader-branching-costs-for-34constant34-conditions), [Jetson](https://forums.developer.nvidia.com/t/performance-cost-of-uniform-branching/335363).
- **Светящаяся кромка фронта**: [GameDev.net](https://gamedev.net/shaderlab/14-sprite-dissolve-effect/), [Codrops](https://tympanus.net/codrops/2025/02/17/implementing-a-dissolve-effect-with-shaders-and-particles-in-three-js/). Кромка — точный интеграл полоски по точке экрана, а не подобранный порог:
  [Quilez](https://iquilezles.org/articles/filterableprocedurals), [ещё](https://iquilezles.org/articles/checkerfiltering/), [GPU Gems](https://developer.nvidia.com/gpugems/gpugems/part-iv-image-processing/chapter-25-fast-filter-width-estimates-texture-maps).
- **Движение**: полсекунды на блок и разгон к краю — [web.dev](https://web.dev/articles/the-basics-of-easing), [кривые, JCGT 2022](https://jcgt.org/published/0011/03/02/paper.pdf); приседание и отдача — [12 принципов](https://www.gamedeveloper.com/production/the-12-principles-of-animation-in-video-games), [пружины](https://gamedeveloper.com/game-platforms/instant-game-feel---springs-explained);
  зачем это вообще — [обзор «ощущения игры»](https://arxiv.org/pdf/2011.09201), [juice](https://www.gameanalytics.com/blog/squeezing-more-juice-out-of-your-game-design). Соседнее в Minecraft: [Chunks fade in](https://modrinth.com/mod/chunks-fade-in).

**Подмена картинки.** Приём общий: прежняя сетка живёт, пока не готова новая, и меняются они одним шагом. Жалобы на обратное —
«чанк исчезает и появляется»: [Unity](https://discussions.unity.com/t/how-to-speed-up-voxel-game-with-surfacenets/770852). В самой игре так до сих пор
моргают поршни — на миг сквозь них видно, что за стеной: [MC-54546](https://bugs.mojang.com/browse/MC-54546). Готового решения для «блоки мира стали кораблём» не нашлось: у одной
сетки подмена одна, а у нас ждать надо сразу мир, корабль и свет обоих.

## Плёнка клея

- **Область видна и за блоками**, но бледнее: без подсказки глубины полупрозрачные коробки не прочесть — [SFU](https://vvise.iat.sfu.ca/user/data/papers/transparency.pdf), [выделение объёма](https://discovery.ucl.ac.uk/10107943/1/Slicing-Volume_IEEEVR20.pdf), [правка вокселей, TUM](https://www.cs.cit.tum.de/fileadmin/w00cfj/cg/Research/Publications/2008/Direct_Volume_Editing/vis08_DVE.pdf).
- **Два прохода вместо текстуры глубины**: щиты обычно сравнивают себя с ней ([Unity](https://discussions.unity.com/t/highlight-intersection-shader/755202), [Godot](https://godotshaders.com/?p=9696), [разбор](https://medium.com/@aarhed/shield-shader-85cdaf903db7)), а она есть не при всех настройках игры. Обратная проверка глубины даёт то же даром.
- **Тонкая линия любой дали** — ширина от `fwidth` и предел снизу: [Golus](https://bgolus.medium.com/the-best-darn-grid-shader-yet-727f9278b9d8) ([код](https://gist.github.com/bgolus/3a561077c86b5bfead0d6cc521097bae)), [Wallace](https://madebyevan.com/shaders/grid), [поле](https://codepen.io/prisoner849/pen/NWrJmrG).
- **Мёд** гуще там, где взгляд идёт вскользь: [TurboSquid](https://resources.turbosquid.com/library-tutorials/honey/), [просвечивающие тела](https://en.wikibooks.org/wiki/GLSL_Programming/Unity/Translucent_Bodies), [Godot](https://godotshaders.com/shader/stylized-skin/). Картинка — из атласа самой игры, поэтому ресурс-паки меняют и её.

## Грави-пушка

- **За точку, а не за середину.** Так держат и [мышиный шарнир Box2D](https://defold.com/examples/physics/box2d_mouse_joint) ([описание](https://docs.ros.org/en/lunar/api/mvsim/html/classb2MouseJoint.html)), и физпушка [Garry's Mod](https://wiki.facepunch.com/gmod/PhysObj:ComputeShadowControl): скорость велят, а
  сила ограничена. Рука, дотянувшаяся издалека, удобнее, чем поход к предмету: [HOMER и Go-Go, Bowman 1997](https://www.cs.princeton.edu/courses/archive/spr01/cs598b/papers/bowman97.pdf), [точность на расстоянии](https://hal.archives-ouvertes.fr/hal-01530558v1).
- **Вес видно по отставанию.** Предмет, который идёт за рукой медленнее, кажется тяжелее: [CHI 2019](https://research.facebook.com/file/208988017925238/Pseudo-Haptic-Weight-Changing-the-Perceived-Weight-of-Virtual-Objects-By-Manipulating-Control-Display-Ratio.pdf), [Moosavi 2023](https://frontiersin.org/articles/10.3389/frvir.2023.973083/full).
- **Торможение без проскока** — корень из оставшегося пути, а у самой цели прямая: так водят дроны ([ArduPilot](https://discuss.ardupilot.org/t/sqrt-controller-logic-in-arducopter-position-control/65039), [разбор](https://nrotella.github.io/journal/arducopter-flight-controllers.html), [поворот](https://www.ardupilot.org/dev/docs/apmcopter-programming-attitude-control-2.html)).
  У них тик в сотые доли секунды, а у нас двадцатая, поэтому в формуле есть и путь за тик, пока моторы сбрасывают скорость: без него ноша проскакивала на 0,39 блока.
- **Поворот мышью.** Две оси экрана понятнее «шара» и точнее его: [Bade, Ritter, Preim 2005](https://typeset.io/pdf/usability-comparison-of-mouse-based-interaction-techniques-93urfv7o3m.pdf), [Rybicki, DeRenzi, Gain 2016](https://people.cs.uct.ac.za/~Jgain/wp-content/papercite-data/pdf/rybicki2016.pdf). «Клавиша и мышь»
  привычны и по соседям: [Gravity Hands](https://www.9minecraft.net/gravity-hands-mod/), [Create: Gravity Gun](https://www.curseforge.com/minecraft/mc-mods/create-gravity-gun).
- **Подсветить ближайшую к лучу цель и дать её взять.** [RayCursor](https://core.ac.uk/download/195862941.pdf): промахов на 82,6 % меньше, а по мелким — на 90,8 %. О том же —
  [Bateman, Mandryk, Gutwin](https://www.cs.usask.ca/documents/technical-reports/2009/TR-2009-03.pdf).
- **Луч.** Кривая от дула через прицел к ноше — [env_quadraticbeam](https://developer.valvesoftware.com/wiki/Env_quadraticbeam), [render.DrawBeam](https://wiki.facepunch.com/gmod/render.DrawBeam); сердцевина, оболочка и бегущие толчки — [разбор](https://d34kmbgkaszffl.cloudfront.net/blog/breaking-down-a-stylized-energy-beam-vfx),
  [Energy Beams](https://godotshaders.com/shader/energy-beams/), [концы](https://godotshaders.com/shader/updated-futuristic-jet-thruster-advanced-end-edge-fading/). Ленту, повёрнутую к глазу, перекручивает, а трубку нет:
  [Russig 2026](https://mt.inf.tu-dresden.de/cnt/uploads/Russig-2026-tubes-or-ribbons.pdf), [realtimevfx](https://realtimevfx.com/t/alignment-of-ribbons/6271), [Unreal](https://forums.unrealengine.com/t/ribbon-used-as-tire-skid-marks-ribbon-is-inconsistent/2718698.md).
- **Предумноженная прозрачность** — и свет, и плёнка за один проход: [PreMulAlpha](https://github.com/dtrebilco/PreMulAlpha), [jvm-gaming](https://jvm-gaming.org/t/pre-multiplied-alpha-for-drawing-particles-in-one-pass/39549?page=2).
- **Тонкое вдали не рябит**, если не бывает тоньше точки экрана: [Chan](https://people.csail.mit.edu/ericchan/articles/prefilter), [Beyond3D](https://beyond3d.com/content/articles/122/3).

## Удары по существам

Мерой урона взята энергия на килограмм тела: [перегрузки и травмы, NAP](https://www.nap.edu/read/609/chapter/6). Она же стоит за правилом
игры: упавший с высоты h приносит в удар `m·g·h`, и каждый блок высоты — половина сердца. Поэтому шкала осталась игровой, а масса и
скорость вошли сами.

**Сила удара.** Врачи и криминалисты меряют тяжесть удара сменой скорости, а не силой:
[SAE 2000](https://saemobilus.sae.org/content/2000-01-0846), [2001](https://doi.org/10.4271/2001-01-0898), [1991](https://saemobilus.sae.org/content/910814),
[2015](https://saemobilus.sae.org/content/2015-01-1418/), [обзор](https://core.ac.uk/download/323509605.pdf), [ещё](https://core.ac.uk/download/228145723.pdf),
[2020](https://pubmed.ncbi.nlm.nih.gov/32413545/), [arXiv](https://arxiv.org/vc/arxiv/papers/0803/0803.2402v1.pdf), [Trinity](https://www.tara.tcd.ie/bitstreams/938d954d-22de-42da-bfce-fae14bc136c1/download),
[Брашов](https://repository.unitbv.ro/bitstreams/9828c578-f77c-4780-8df5-5daeb4b8654a/download). У Minecraft смена скорости уже имеет цену —
это падение. Поэтому стена на скорости `v` ранит как падение с той же скоростью.

**Ошибки других.** Урон по силе скачет от кадра к кадру и считается по нескольку раз:
[Unity](https://discussions.unity.com/t/impact-damage-after-multiple-hits/879807), [нулевой импульс в Unreal](https://forums.unrealengine.com/t/event-hit-normal-impulse-is-always-zero/290572),
[Roblox](https://devforum.roblox.com/t/how-do-i-take-damage-based-on-the-velocity-of-an-object/626805/6), [раз](https://forums.unrealengine.com/t/how-can-you-make-a-physics-damage-system/88029),
[два](https://forums.unrealengine.com/t/momentum-based-damage/2593369), [три](https://forums.unrealengine.com/t/calculate-impact-force/394682), [четыре](https://forums.unrealengine.com/t/player-knockback/414898/12),
[пять](https://forums.unrealengine.com/t/detecting-magnitude-of-physics-impacts-on-the-player/2675298); что знает о столкновении сам контроллер:
[Unity](https://docs.unity3d.com/Packages/com.unity.charactercontroller@1.0/api/Unity.CharacterController.KinematicCharacterHit.html), [ControllerColliderHit](https://docs.unity.com/en-us/engine/6000.5/script-reference/unityengine/controllercolliderhit.md).

**Кто решает.** Сервер видит корабль раньше игрока, игрок — позже. Решает тот, кого ударило, а сервер проверяет, возможен ли такой удар:
[компенсация задержки, Photon](https://doc.photonengine.com/fusion/v2/manual/advanced/lag-compensation), [Bolt](https://doc.photonengine.com/bolt/v1/community-wiki/bolt-essentials/lag_compensation),
[Netick](https://netick.gitbook.io/v1/lag-compensation), [MechWarrior Online](https://www.gamedeveloper.com/programming/why-making-multiplayer-games-is-hard-lag-compensating-weapons-in-mechwarrior-online),
[снаряды](https://medium.com/@geretti/netcode-series-part-4-projectiles-96427ac53633), [машины в Roblox](https://devforum.roblox.com/t/car-collisions-now-working-correctly-i-currently-understand-the-engine-issue/1416726),
[ещё](https://devforum.roblox.com/t/collision-physics-lag/2303161), [ещё](https://devforum.roblox.com/t/cars-that-hit-and-be-hit/115505/14), [власть сервера](https://create.roblox.com/docs/en-us/projects/server-authority.md),
[Unity](https://discussions.unity.com/t/car-collision-in-a-multiplayer-game/604288).

## Существа телами

**Сколько силы дать персонажу.** Персонаж, который двигает тела сам, у всех движков либо бесконечно силён, либо дрожит. Jolt даёт ему массу
и предел силы: 70 кг и 100 Н, чтобы он не сдвинул дом
([настройки](https://jrouwe.github.io/JoltPhysics/class_character_virtual_settings.html),
[устройство](https://jrouwe.github.io/JoltPhysics/class_character_virtual.html)); Unity считает импульс по массам
([взаимодействие с телами](https://docs.unity3d.com/Packages/com.unity.charactercontroller@1.1/manual/dynamic-body-interaction.html)).
Там предел стоит вокруг решателя, а у нас он — строка внутри: сила сама находится вместе с касаниями и не дрожит.

**Сколько силы у живого.** Человек в перетягивании каната — около 1000 Н ([xkcd](https://what-if.xkcd.com/127/)). Герой Minecraft поднимает
кубометр золота, поэтому сил ему дано 30 собственных весов.

**Живой конец верёвки.** Натянутая верёвка гасит скорость наружу, и выходит маятник: так устроены
[Hookline](https://modrinth.com/mod/hookline) и [grapplemod](https://github.com/yyon/grapplemod).

## Взрывы

Движки игр толкают тело одной силой в ближайшую точку, спадающей с расстоянием: [Unity](https://docs.unity3d.com/ScriptReference/Rigidbody.AddExplosionForce.html), [ещё](https://docs.unity3d.com/Packages/com.unity.physics@1.1/api/Unity.Physics.Extensions.PhysicsComponentExtensions.ApplyExplosionForce.html).
Стены обычно не считают, советуют проверять лучами: [Urho3D](https://discourse-urho3d.github.io/t/rocket-explosions/5955), [Godot](https://ask.godotengine.org/3050/best-way-to-blow-objects-away-from-an-explosion).
Для корабля одной точки мало: плот должно подбрасывать плашмя, а рванувшее у борта — разворачивать. Поэтому давление берём на каждую видимую грань. Силу — у самой игры: человек у взрыва отлетает
на блок за тик, отсюда 1300 кг·блок/с на блок², спад до двух радиусов. И закон сохранения: взрыв внутри закрытого корпуса его не двигает.

## Звук и частицы

- Громкость удара — по энергии, высота — по массе: [обзор Menzies](https://eprints.soton.ac.uk/371719/1/menzies2007b.pdf), [физическое аудио](https://eprints.soton.ac.uk/371717/1/10.1.1.149.9848.pdf),
  [Microsoft Research](https://microsoft.com/en-us/research/?p=309038), [Sumo](https://forums.unrealengine.com/t/sumo-studio-ultimate-c-immersive-physics-sound/2877492), [Unreal](https://forums.unrealengine.com/t/dynamic-sound-playing-from-physicsactor/2843494.md),
  [Construct](https://www.construct.net/forum/construct-2/beginners-questions-19/volume-depending-on-impact-for-111445), [Wwise](https://scil-wiki.su.edu/books/audio/page/posting-sounds-on-collision-9ti/export/pdf), [PlayCanvas](https://forum.playcanvas.com/t/dynamic-sound-volume-based-on-collision-weight/17376).
- Частица рождается в осях корабля, а дальше живёт в мире и теряет скорость корабля в воздухе: [сетка, идущая с телом](https://research.nvidia.com/publication/2010-02_interactive-fluid-particle-simulation-using-translating-eulerian-grids),
  [вихри](https://people.csail.mit.edu/boolzhu/papers/sph_vortex.pdf), [Unity](https://docs.unity3d.com/ScriptReference/ParticleSystemSimulationSpace.html), [ещё](https://docs.unity3d.com/ScriptReference/ParticleSystem.MainModule-simulationSpace.html),
  [ещё](https://docs.unity3d.com/2017.3/Documentation/ScriptReference/ParticleSystem.VelocityOverLifetimeModule-space.html), [дым на ходу](https://discussions.unity.com/t/smoke-on-a-moving-object/783541), [jME](https://hub.jmonkeyengine.org/t/trail-particlemanager/450),
  [Blender](https://developer.blender.org/T53297), [Houdini](https://www.sidefx.com/ja/forum/post/387302/), [дым поезда](https://blenderartists.org/t/smoke-out-of-a-moving-train/498927).
- Эффект Доплера игре не нужен, источник звука просто едет с кораблём: [OpenAL](https://hackage.haskell.org/package/OpenAL-1.3/docs/Sound-OpenAL-AL-Doppler.html), [LWJGL](https://legacy.lwjgl.org/documentation_openal_07.php.html), [лекции](https://wiki.eecs.yorku.ca/course_archive/2020-21/F/4462/_media/module10-openal.pdf).

## Дрожь и сила удара

- Скорость земли падает как расстояние в степени −1,7: замеры при уплотнении грунта падающим грузом, [Mayne 1984](https://www.academia.edu/58394928/Ground_Response_to_Dynamic_Compaction),
  [ISSMGE](https://www.issmge.org/uploads/publications/84/52/GEO11Paper581.pdf). Что из этого замечает человек: [IOA](https://www.ioa.org.uk/system/files/proceedings/jm_nelson_human_response_to_blast_induced_ground_vibration_-_the_experiences_of_loacal_authority_environment.pdf),
  [вертикаль чувствуют сильнее](https://www.ioa.org.uk/system/files/proceedings/ra_carman_experience_with_community_response_to_the_groundborne_vibration_from_construction_activity_when_eva.pdf),
  [шкала Calgary](https://www.calgary.ca/Transportation/Roads/Documents/Truck-and-dangerous-goods/Human-Response-to-Traffic-Vibrations-Scale.pdf).
- Тряска камеры — квадрат силы, поворот, а не сдвиг: [GDC](https://gdcvault.com/play/1023146/Math-for-Game-Programmers-Juicing), [Bevy](https://bevy.org/examples/camera/2d-screen-shake/);
  её должно быть можно выключить: [Xbox XAG 117](https://learn.microsoft.com/en-us/gaming/accessibility/xbox-accessibility-guidelines/117).
- Кратер и выброс из него: [кратеры](https://arxiv.org/abs/cond-mat/0301549), [выброс](https://www.osti.gov/biblio/6268093), [медленный удар о сыпучее](https://arxiv.org/pdf/2207.02897).

## Пыль и осколки

- Клуб — готовая картинка объёма со светом с шести сторон: [Unity](https://docs.unity3d.com/Packages/com.unity.visualeffectgraph@17.0/manual/six-way-lighting.html),
  [там же о дыме](https://unity.com/blog/engine-platform/realistic-smoke-with-6-way-lighting-in-vfx-graph). Мягкий край у земли: [NVIDIA](https://developer.download.nvidia.com/whitepapers/2007/SDK10/SoftParticles_hi.pdf),
  цена большой прозрачности: [GPU Gems 3](https://developer.nvidia.com/gpugems/gpugems3/part-iv-image-effects/chapter-23-high-speed-screen-particles), [PowerVR](https://docs.imgtec.com/performance-guides/graphics-recommendations/html/topics/optimal-particle-rendering-on-powervr.html).
- Клубится в вихревом поле без сгущений: [Bridson](https://www.dneg.com/wp-content/uploads/2022/11/2007.pdf), [Schechter, Bridson](https://www.cs.ubc.ca/~rbridson/docs/schechter-sca08-turbulence.pdf).
- Расходится низким кольцом, как базисная волна: [OSTI](https://www.osti.gov/biblio/4180701), [USGS](https://www.usgs.gov/publications/base-surge-recent-volcanic-eruptions), [тяжёлый газ](https://arxiv.org/pdf/2101.04384).
- Катится, пока не наберёт воздуха: [течения с частицами](https://people.maths.bris.ac.uk/~maajh/PDFPapers/PRSpyro.pdf), [двухслойные модели](https://pmc.ncbi.nlm.nih.gov/articles/PMC8333357), [пыль от сноса зданий](https://www.pnnl.gov/news-media/dust-busters).
- Приёмы художников: [80.lv](https://80.lv/articles/powerful-impact-vfx-with-destruction-in-unreal-engine-5), [стилизованные взрывы](https://quirkbit.itch.io/adrift-arena/devlog/122433/creating-stylised-explosions).

## Звук удара

- Полный синтез пробовали и выбросили: стекло в нём звенело нотами втрое чище, чем в записях самой игры. Поэтому звук собирается из зёрен
  записей: [Square Enix](https://www.ntnu.edu/documents/1001201110/1266017954/DAFx-15_submission_7.pdf/e66b153c-1b7b-4c29-b13c-83197d5c7c92), [Picard, Tsingos, Faure](https://inria.hal.science/inria-00394469),
  [Crackdown 2](https://www.microsoft.com/en-us/research/?p=186041), вариации из одной записи — [Аалто](https://acris.aalto.fi/ws/portalfiles/portal/67780224/DAFx20in21_paper_22.pdf).
- Слои «удар, толчок, хруст, осколки» и вещество в каждом: [Red Faction](https://designingsound.org/2010/04/01/audio-implementation-greats-6-physics-audio-part-1/), [Force Unleashed](https://designingsound.org/2010/04/audio-implementation-greats-7-physics-audio-part-2/),
  [стекло The Last of Us Part II](https://www.gamespot.com/articles/the-complex-system-behind-breaking-glass-in-the-la/1100-6480713/), [слои взрыва](https://pixflow.net/blog/explosion-sound-effects-a-complete-guide).
- Что слышно в ударе: материал — по затуханию, [Klatzky, Pai, Krotkov](https://www.cs.ubc.ca/labs/lci/papers/docs2000/pai-KlaPai00.pdf); размер — по низу и силе, [Grassi](https://dpss.psy.unipd.it/~massimiliano.pastore/papers/Grassi&al_2013.pdf);
  шорох сыпучего — из песчинок, [PhISM](https://caml.music.mcgill.ca/~gary/618/week12/phism.html), [Cook](https://soundlab.cs.princeton.edu/publications/billsgait.pdf); осколки — [Zheng, James](https://research.cs.cornell.edu/FractureSound),
  [шум ускорения](https://research.cs.cornell.edu/Sound/proxy/FasterAccelerationNoise_SCA2012.pdf).
- Отзвук — шум, который спадает по формуле Эйринга: [линии задержки](https://www.dsprelated.com/freebooks/pasp/FDN_Reverberation.html), [Acoustic Texture](https://research.cs.cornell.edu/ambientsound/acoustictexture).

## Блоки и руки на движущемся корабле

Луч переводится в оси корабля, а не блоки — в мир. На время действия игрок «в гостях» во дворе (`entity/Visit`): чужой мод видит
обычные блоки и обычного игрока рядом. Опыт: [палуба в Unreal](https://forums.unrealengine.com/t/walking-on-a-moving-ship-sea-of-thieves-space-engineers-style/210715), [задержка](https://forums.unrealengine.com/t/multiplayer-physics-lag/507485),
[луч отстаёт от тела](https://discussions.unity.com/t/raycast-lagging-behind-collider/854306), [клиент отстаёт от корабля](https://discussions.unity.com/t/client-lagging-behind-spaceship/937463), [вложенные тела](https://discussions.unity.com/t/nested-entities-parts-not-rolled-back/1539256),
[привязка к физическому кораблю](https://forums.unrealengine.com/t/problem-with-attaching-objects-to-a-moving-physics-based-actor-ship-in-ue5/2353277), [игрок на корабле](https://forums.unrealengine.com/t/how-to-replicate-player-on-ship/440318), [луч по блокам](https://docs.rs/parry3d/latest/src/parry3d/query/ray/ray_voxels.rs.html),
[ещё](https://docs.rs/roxlap-scene/0.4.1/src/roxlap_scene/addr.rs.html), [грань блока](https://discussions.unity.com/t/how-can-i-detect-which-face-of-a-voxel-block-was-hit-using-a-raycast-in-unity/1690352), [разреженные октодеревья](https://www.nvidia.com/docs/IO/88889/laine2010i3d_paper.pdf),
[Valkyrien Skies](https://modrinth.com/mod/valkyrien-skies), [их вопросы](https://blog.curseforge.com/valkyrien-skies-mod-faqs/), [War and Peace](https://www.curseforge.com/minecraft/mc-mods/valkyrien-skies-war-and-peace), [ещё](https://www.curseforge.com/projects/1524351).

## Ходьба по сети и плавность

- Место игрока передаётся от корабля, на котором он стоит: [Buoyancy и сеть](https://www.indiedb.com/news/advanced-buoyancy-movement-and-physics-networking-devblog-9-part-i), [Smooth Sync](https://forums.unrealengine.com/t/smooth-sync-sync-your-transforms-smoothly-across-the-network/112583/602),
  [Unreal](https://forums.unrealengine.com/t/multiplayer-how-to-get-smooth-character-interpolation-on-moving-platforms-without-jittering/108500), [вращение](https://forums.unrealengine.com/t/character-movement-replication-not-working-on-moving-and-rotating-platform-base/2701381), [Unity](https://discussions.unity.com/t/moving-platform-client-desync/1576356),
  [смена родителя](https://discussions.unity.com/t/how-to-reparent-an-object-in-unity-netcode/952393), [Godot](https://forum.godotengine.org/t/multiplayer-moving-platforms-stutter/148498.md), [контроллер Unity](https://docs.unity3d.com/Packages/com.unity.charactercontroller@1.2/manual/moving-platforms.html).
- Прыжок уносит скорость палубы: [Unreal](https://forums.unrealengine.com/t/ue5-4-character-movement-not-inheriting-velocity-when-jumping-off-of-moving-object/1838175), [Roblox](https://devforum.roblox.com/t/inheriting-velocity-of-parts-below-while-jumping/243334), [лодка](https://devforum.roblox.com/t/maintain-momentum-on-boat-when-player-jumps/3828349).
- Между снимками — путь по кривой с ровными часами: [Gaffer on Games](https://gafferongames.com/post/snapshot_interpolation), [GameDev](https://gamedev.net/forums/topic/694555-snapshot-interpolation/5368025/), [Unity](https://docs.unity3d.com/Packages/com.unity.netcode@1.6/manual/interpolation.html),
  [дрожь на платформе](https://forums.unrealengine.com/t/players-jitters-on-moving-platform/551011). Дрожь вдали от нуля: [MC-185468](https://bugs-legacy.mojang.com/browse/MC-185468), [Дальние земли](https://minecraft.wiki/w/Far_Lands_(Java_Edition)), [Vector Render](https://modrinth.com/mod/vector-render).
- **Когда вести опаздывают.** Лучше всего это изучено на звонках по сети: там тоже нельзя ни рвать, ни отставать зря.
  - Запас берут по худшим из недавних опозданий, а не по среднему: [Ramjee, 1994](https://www.microsoft.com/en-us/research/?p=328670), [Moon, Kurose, Towsley, 1998](https://www.comp.nus.edu.sg/~cs5248/0405S1/l04/moon98playout.pdf), [NetEQ](https://webrtc.googlesource.com/src/+/79d8df02/modules/audio_coding/neteq/delay_manager.cc).
    Отступают быстро, нагоняют медленно: [Theria](https://raw.githubusercontent.com/ajhahnde/Theria/main/src/net/snapshot_interpolator.gd).
  - Запас меняют, понемногу растягивая и сжимая время, а не рывком между фразами: [Shallwani, 2003](https://www.mmsp.ece.mcgill.ca/Theses/2003/ShallwaniT2003.pdf). Самый ровный ход, при котором данных хватит, ищут и для видео: [Salehi и другие, 1996](https://web.cs.umass.edu/publication/docs/1996/UM-CS-1996-029.pdf).
  - Дальше известного показывают недолго: [в Source](https://developer.valvesoftware.com/wiki/Source_Multiplayer_Networking) — до четверти секунды, у [Colyseus](https://docs.colyseus.io/netcode/recipes) — так же с пределом.
  - У нас меряются не задержки, а сам известный путь: на сколько шагов он прирастал за тик. Поэтому одно правило годится и для дрожи сети, и для медленного сервера, и для запнувшейся игры. Время пакетов не сверяется, чужие формулы не взяты
    (рядом патенты [US 10,857,459](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/10857459) и [US 7,577,565](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/7577565)).

## Кто рядом с точкой

Сетки с клетками разного размера: [глава о столкновениях, Real-Time Rendering](https://mail.realtimerendering.com/Real-Time_Rendering_4th-Collision_Detection.pdf),
[диплом Чалмерса о структурах поиска](https://odr.chalmers.se/bitstreams/1c2271df-d407-4139-ae1e-04d388ebc234/download),
[сравнение с деревьями](https://gamedev.net/forums/topic/661021-quad-trees-vs-r-trees-vs-spacial-hashmaps/5358776/); рядом —
[sweep and prune](https://mathweb.ucsd.edu/~sbuss/ResearchWeb/EnhancedSweepPrune/SAP_paper_online.pdf): он хорош для пар, а у нас спрашивают
точку, тысячи раз за тик. Переезд между сетками с запаздыванием — своё: конструкция, чья коробка дышит от поворота, прыгала бы туда и обратно.

## Показ и свет

- **Объём света на видеокарте, а не в сетке.** Так делает [Flywheel](https://git.grimmauld.de/mirrors/Flywheel/src/commit/2837762cbf37b13b13ce780fabf741bf53052063) ([раз](https://git.grimmauld.de/mirrors/Flywheel/commit/246939b6a53802608f825b61593a3493f83044e8.diff), [два](https://git.grimmauld.de/mirrors/Flywheel/commit/1ea94a859edeb24d2543d1e478d612f54f34a28e)): секции света и таблица номеров в буфере. В [Teardown](https://acko.net/blog/teardown-frame-teardown/) свой объём у каждого предмета.
  У нас вместе: у корабля свой объём, у мира свои страницы, и каждая вершина читает оба. Поэтому корабль и мир освещают и затеняют друг друга, а сетки при полёте прежние.
- Освещённость с убыванием по заполненности вокруг точки закрыта патентом [US 9,245,376](https://patents.justia.com/patent/9245376): её формулы не берём. Свет считаем по правилам самой игры.
- Ещё о свете в клетках: [Luminal spaces](https://lisyarus.itch.io/luminal-spaces). В 26.2 устройство конвейеров игры меняется: [список](https://docs.neoforged.net/primer/docs/26.2/).
- Порядок прозрачного: [Sodium](https://hackmd.io/@douira100/sodium-sl-gfni), [раз](https://hexahedra.blogspot.com/2012/06), [два](https://gamedev.net/forums/topic/702517-rendering-order-blending-and-performance/5407415/), [три](https://www.gamedev.net/forums/topic/342886-transparent-objects/?page=2). Внутри секции — по граням, между секциями — по расстоянию.
- Свет мира на движущемся корабле и свет корабля на мире: [Contraption Lights](https://modrinth.com/mod/contraption-lights), [Iris и Flywheel](https://www.curseforge.com/minecraft/mc-mods/iris-flywheel-compat), [быстрые запросы видимости](https://www.cs.purdue.edu/cgvlab/papers/popescu/popescuFRSI_TVCG2018.pdf),
  [воксельный свет](https://diglib.eg.org/bitstreams/16460d30-fb65-401e-8473-375c528bc25b/download), [конусы](https://cgvr.cs.uni-bremen.de/theses/finishedtheses/VoxelConeTracing/S4552-rt-voxel-based-global-illumination-gpus.pdf), [просветы в Space Engineers 2](https://support.keenswh.com/spaceengineers2/pc/topic/55246-bug-subgrid-light-sources-completely-bypass-main-grid-occlusion-light-tightness).

## Вода внутри корпуса

- **Все прячут море внутри лодки маской**, и почти у всех она заранее нарисована под одну лодку: [Crest](https://crest.readthedocs.io/en/stable/user/clipping.html), [Unreal](https://forums.unrealengine.com/t/hiding-water-surface-inside-a-boat/387851.md),
  [ещё](https://answers.unrealengine.com/questions/461081/view.html), [Godot](https://forum.godotengine.org/t/how-to-hide-the-water-plane-inside-a-boat/27380), [Unigine](https://developer.unigine.com/forum/topic/1687-solved-water-in-ship/), [Roblox](https://devforum.roblox.com/t/how-do-i-mask-the-water-line-inside-of-my-submarine/1988911), [Unity](https://discussions.unity.com/t/hollow-boat-effect/818410).
  У нас корабль любой формы и меняется на ходу, поэтому маска — по клеткам: сухие клетки уже нашёл движок, шейдер воды читает их из того же объёма, где лежит свет.
- Сама игра этого не умеет и для лодок прячет воду плоским куском: [MC-229402](https://bugs-legacy.mojang.com/browse/MC-229402). Моды для кораблей ставят в трюм блоки воздуха или осушают его: [VS Waterworks](https://www.curseforge.com/minecraft/mc-mods/vs-waterworks), [Valkyrien Skies](https://www.curseforge.com/minecraft/mc-mods/valkyrien-sails).
- Затопление отсек за отсеком, поверхность — ровная плоскость в каждом: [Still Wakes the Deep](https://www.unrealengine.com/en-US/blog/making-waves-developing-realistic-water-mechanics-for-still-wakes-the-deep-in-ue5).
- **Пробитый отсек остаётся отсеком.** Корабелы считают его двумя способами: вода в нём — груз или отсека будто нет, и спрямляющий момент выходит один и тот же
  ([учебник](https://ocw.snu.ac.kr/sites/default/files/NOTE/11-NAC-Static%20Equilibrium%20State%20after%20Flooding%28160213%29.pdf), [флот США](https://man.fas.org/dod-101/navy/docs/swos/dca/stg4-03.html)). У нас — груз: его можно вычерпать, а через
  дыру он прибывает сам. Затопление во времени, приток по Бернулли с поправкой на край дыры: [сравнение программ](https://strathprints.strath.ac.uk/id/eprint/78168), [Ruponen 2019](https://link.springer.com/article/10.1007%2Fs13437-019-00186-8), [Braidotti 2024](https://arts.units.it/bitstream/11368/3088038/1/jmse-12-01367.pdf),
  [Гамбург](https://tore.tuhh.de/bitstreams/1396f96c-04c7-4b75-a6eb-41433e3d0dbf/download). Какую дыру считать уже открытым морем, никто из них не говорит: половина поперечника отсека — наше правило.

## Дождь на палубе и сухая каюта

- **Обычный способ — карта глубины сверху**: что ниже неё, то сухо. [ATI, 2006](https://advances.realtimerendering.com/s2006/Chapter3-Artist-Directable_Real-Time_Rain_Rendering_in_City_Environments.pdf) ([слайды](https://advances.realtimerendering.com/s2006/Tatarchuk-Rain.pdf)), [Final Fantasy XV](https://history.siggraph.org/wp-content/uploads/2022/09/2016-Talks-Elcott_Rendering-Techniques-of-Final-Fantasy-XV.pdf),
  [Unity](https://assetstore-fallback.unity.com/packages/tools/particles-effects/dynamic-rain-wetness-226176), [ещё](https://moverotateresize.itch.io/dynamic-rainwetness), [Flax](https://forum.flaxengine.com/t/depthoccluded-rain/2550), [обзор](https://www.pcgamer.com/uk/how-developers-make-perfect-rain-in-games/), [кино](https://www.fxguide.com/?p=42356).
  У Minecraft такая карта уже есть — карта высот. Не хватает в ней только кораблей, и вторая карта ради них не нужна: столбцов дождя у игрока 441, и для каждого вертикаль проходится сквозь блоки корабля. Это точно при любом крене и стоит 0,2 мс.
- Погода внутри кораблей — известная беда: [Space Engineers](https://support.keenswh.com/spaceengineers/pc/topic/weather-effects-inside-ships-and-buildings), [Empyrion](https://empyriononline.com/threads/outside-weather-can-get-inside-a-structure-when-terrain-inside-is-touched-00450.100651/).

## Сохранение

Все теряют игрока одинаково: персонаж загружается раньше пола и проваливается. [Unreal](https://forums.unrealengine.com/t/preventing-player-from-falling-through-newly-streamed-levels/72248/22), [ещё](https://forums.unrealengine.com/t/level-streaming-character-falls-when-a-level-is-loaded/464323),
[ещё](https://forums.unrealengine.com/t/open-level-causes-character-to-fall-through-everything/458519/6), [Empyrion](https://empyriononline.com/threads/powering-off-landed-ship-causes-repositioning-of-player-inside-it-7725.96611/), [ещё](https://empyriononline.com/goto/post?id=424983),
[Space Engineers](https://support.keenswh.com/spaceengineers/pc/topic/25233-bug-death-when-exiting-cryocockpit-after-a-dedicated-server-restart), [криокамеры](https://spaceengineerswiki.com/Cryo_Chamber), [их сбои](https://support.keenswh.com/spaceengineers/pc/topic/cryo-chambers-functioning-badly),
Minecraft: [MC-136760](https://bugs-legacy.mojang.com/browse/MC-136760), [MC-300015](https://mojira.dev/MC-300015), [Spigot](https://hub.spigotmc.org/jira/si/jira.issueviews:issue-html/SPIGOT-3894/SPIGOT-3894.html), [Sable Chunk Fix](https://www.modpackindex.com/mod/241598/sable-chunk-fix).

Взяли из них одно правило: место хранится от корабля ([Unreal так и делает](https://docs.unrealengine.com/4.26/en-US/API/Runtime/Engine/GameFramework/ACharacter/SaveRelativeBasedMovement/index.html), [обсуждение](https://forums.unrealengine.com/t/use-relative-character-replication-when-attached-resolved/1913738.md),
[платформы](https://code.tutsplus.com/platformer-mechanics-moving-platforms--cms-29344t)), а само существо — в файле корабля, поэтому раньше него появиться не может.

## Рельсы на палубе

- **Стык придумали на железнодорожных паромах**: край судна делают уступом под сходни, чтобы у рельсов не было ступеньки, а сходни подстраивают по высоте: [linkspan](https://en.wikipedia.org/wiki/Linkspan). У нас вместо сходней запас:
  вверх 0,3 блока, вниз 0,6, вдоль 0,75.
- Стальное колесо на рельсе тормозится на 0,001–0,002 своего веса, трогается с 0,008: [Wikipedia](https://en.wikipedia.org/wiki/Rolling_resistance), [таблица](https://engineeringtoolbox.com/amp/rolling-friction-resistance-d_1303.html), [обсуждение](https://www.physicsforums.com/threads/what-is-the-best-method-for-calculating-rolling-resistance-in-train-carriage.927850/).
  Взяли 0,05: с настоящим груз ползал бы по палубе от любой волны.
- Готового решения для вагонеток на кораблях в модах не нашлось. Ближайшие двигают рельсы вместе с составом: [Movable Tracks](https://modrinth.com/mod/movable-tracks), [Loconautics](https://www.curseforge.com/minecraft/mc-mods/loconautics).

## Слух на кораблях

Общие правила — [Sculk Sensor](https://minecraft.fandom.com/wiki/Sculk_Sensor). О том, как слышат датчики чужих модов с кораблями, ничего не нашлось.

## Каким быть моду и его API

- «Создать систему, из которой забавное выходит само», а не придумывать забавное по одному —
  [авторы Tears of the Kingdom](https://www.denofgeek.com/games/tears-of-the-kingdoms-developers-share-a-lesson-more-developers-should-follow/).
- Книга правил Mojang — [Minecraft Game Design](https://archive.org/stream/minecraft-game-design/Minecraft_Game_Design_-_Complete_Edition_djvu.txt):
  «You are not wearing a HUD», у предмета лучше несколько применений, а мод должен ясно говорить, где и зачем он от правил отступает.
- От простого к сложному одной дорогой, без переписывания — [так устроен Keras](https://keras.io/about). Отсюда три этажа API.
- Чужие аддоны ломает смена API: [Valkyrien Skies 2.4](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/blob/1.20.1/main/changelog.md)
  потребовала обновить все сразу. У Fabric правило обратное — [совместимость назад](https://github.com/opekope2/fabric/blob/1.20.6/CONTRIBUTING.md).
- Соседи: [Create Aeronautics](https://www.minecraft-guides.com/mod/create-aeronautics/) — для первого взлёта нужны сборочная линия и
  185 блоков оболочки; тик с летящим самолётом [в одном отчёте](https://github.com/ryanhcode/sable/issues/1594) — 56 мс.
  [Sails and Airships](https://modrinth.com/mod/sails-and-airships) — взрывы корабль в пути не ломают, редстоун стоит, собрать можно только
  на плаву.
- Больше всего игроков кораблей злит [потеря корабля вместе с добром](https://vaporlens.app/app/1931180/lost_skies), а из ветра — встречный:
  [Wind Waker](https://zeldauniverse.net/2019/01/29/princess-zeldas-study-why-the-sail-in-wind-waker-wasnt-always-swift/),
  [Valheim](https://steamcommunity.com/app/892970/discussions/0/3763354579688897255).
- Раздача тяги винтам, стоящим где угодно, — задача наименьших квадратов с пределами:
  [обзор и новый способ](https://arxiv.org/abs/2510.08119). Рядом [патент](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/11912426)
  на распределённое управление полётом: его формул не брать.
- **Документы соседа.** В [вики Sable](https://github.com/ryanhcode/sable/wiki) четыре страницы: свойства блоков и измерений датапаком, существа на
  кораблях. Силы, шарниры, события и рождение конструкций из кода не описаны вовсе. У нас это главное в `docs/api.md`. Хорошая мысль у них —
  [Sable Companion](https://github.com/ryanhcode/sable-companion) (MIT): крошечная библиотека, которую чужой мод вкладывает в себя и которая без Sable
  отвечает «кораблей нет». Сделать такую же, когда API устоится.
- **Как люди соединяют конструкции** — [SableClevisLib](https://github.com/MIKOALOPEX/SableClevisLib) (MIT, прислал Log), шарниры поверх Sable. Берём мысли, не код:
  - шарнир — описание, а не ручка движка: у него стадии «ждёт, работает, сломан, убран», выгрузился корабль — ждёт его, землёй не подменяет;
  - приказ мотору — отдельно от описания и в сохранение не попадает: мышцам червя велят каждый тик;
  - стыковка: притянуть грань к грани, выровнять, сварить; шарниры в копии чертежа; езда по кривой.
  - Не берём подгонку жёсткости под массу, повторные попытки и опрос живых ручек: пружину и мотор любой силы наш решатель держит неявно.
- **Рисование чужих движков.** У Create свой рисовальщик — Flywheel ([порт на Fabric 1.21.11](https://github.com/ZurrTum/Create-Fly), CC0): шестерни
  живут на видеокарте, и сдвинутый корабль они не замечают. Но у него есть «вложенная среда»: начало координат, матрица и свет, общие для всего,
  что в неё положено, — так едут его собственные поезда. Нашему API хватит трёх вещей: корабль появился, вот его матрица на этот кадр, корабль исчез.
  Обычным блокам и их рисовальщикам не нужно ничего.
- Правила Keras для самого API ([их список](https://github.com/keras-team/governance/blob/master/keras_api_design_guidelines.md)): одно главное понятие, не больше двух-трёх;
  самый простой вызов со значениями по умолчанию — он же почти самый правильный.

## API сил и шарниров

Смотрели, как это устроено там, где людей, пишущих с готовой физикой, миллионы.

- **У всех одни и те же понятия:** цель, наибольшая сила, наибольшая скорость, отзывчивость, пределы, прочность, отдача на второе тело. Roblox —
  [движители](https://create.roblox.com/docs/physics/mover-constraints.md), [механические связи](https://create.roblox.com/docs/physics/mechanical-constraints.md),
  [петля](https://create.roblox.com/docs/physics/constraints/hinge.md), [AlignPosition](https://create.roblox.com/docs/physics/constraints/align-position.md);
  Garry's Mod — [constraint](https://wiki.facepunch.com/gmod/constraint); Box2D — [шарниры](https://box2d.org/documentation/md_simulation.html).
- **Пружина — частотой и затуханием,** а не жёсткостью: так у [Box2D](https://box2d.org/documentation/md_simulation.html) и в
  [Avian](https://docs.rs/crate/avian3d/0.6.1/source/src/dynamics/joints/motor.rs): числа не надо подбирать под массу.
- **Мотор ограничен силой,** и предел — это сила за шаг: [Unity Physics](https://blog.unity.com/de/engine-platform/motors-in-unity-physics). Там же
  предостережение: скачок угла на 360° раскачивает мотор. Мы считаем обороты целиком.
- **Встать точно и не проскочить** — «корневой» регулятор автопилота: вблизи скорость идёт за расстоянием, вдали — как корень
  ([описание](https://discuss.ardupilot.org/t/looking-for-your-help-on-the-apm-flight-control-algorithm/6768),
  [зачем](https://groups.google.com/g/drones-discuss/c/FKttkFcAPU8/m/_xlYtPM1EAAJ)). Лифт, тормозящий сильнее 1 g,
  [поднимает пассажира в воздух](https://elevatorworld.com/?p=111481); у нас обычное торможение — половина.
- **События — после шага, списком,** а ссылки на тела — номера с поколением: [Box2D 3](https://box2d.org/posts/2023/01/starting-box2d-3.0/).
- **Чего боятся авторы аддонов.** Valkyrien Skies ([выпуски 2.4.0–2.4.11](https://github.com/ValkyrienSkies/Valkyrien-Skies-2/releases)): новый API потребовал
  переделать все аддоны; только что созданный шарнир бил огромной силой; сохраняться шарниры научились лишь в 2.4.11. Отсюда наши правила: соединённое
  стоит как стояло, шарнир хранит себя сам, а подписи API сверяются с прошлым выпуском.
- **Правила совместимости** — [Evolving Java-based APIs](https://wiki.eclipse.org/Evolving_Java-based_APIs_2) и пометка
  [`NonExtendable`](https://javadoc.io/static/org.jetbrains/annotations/20.1.0/org/jetbrains/annotations/ApiStatus.NonExtendable.html): интерфейс, который чужие не
  реализуют, можно дополнять. Свои данные на корабле — по образцу [Data Attachments](https://docs.fabricmc.net/develop/serialization/data-attachments).
- **Примеры в документах — из проверяемого кода,** как [у самого Fabric](https://docs.fabricmc.net/contributing).

## Тяга, крылья и штурвал

Искал 28 и 29 декабря 2026.

| Вопрос | Источник | Что взяли |
|---|---|---|
| Как тяга зависит от скорости | [NASA: тяга винта](https://www1.grc.nasa.gov/beginners-guide-to-aeronautics/propeller-thrust), [модели тяги, Virginia Tech](https://archive.aoe.vt.edu/lutze/AOE3104/thrustmodels.pdf), [MIT](https://web.mit.edu/16.unified/www/SPRING/propulsion/UnifiedPropulsion7/UnifiedPropulsion7.htm) | Кривая «сила от скорости» — ломаная: ею описываются и винт, и ракета, и тормоз |
| Винт в косом потоке | [Qeios](https://www.qeios.com/read/WG08LV.2/pdf) | Не считаем: берётся скорость вдоль оси |
| Кому из двигателей сколько тянуть | [Smeur и др., TU Delft, 2017](https://repository.tudelft.nl/record/uuid:54c4659a-3a6d-4d44-873d-aec6ae5e2376), [Petersen и Bodson](https://pubweb.eng.utah.edu/~bodson/pdf/Constrained%20Quadratic%20Programming%20Techniques%20for%20Control%20Allocation.pdf), [обзор, Милан](https://www.politesi.polimi.it/retrieve/59a0459d-020b-404c-aaba-66ad3327a784/2023_04_Tagnin_01.pdf) | Наименьшие квадраты с весами: важному — больший вес |
| Что важнее, когда сил не хватает | [PX4: смешение](https://docs.px4.io/v1.12/en/concept/mixing), [почему рыскание слабее](https://discuss.px4.io/t/why-px4-uses-both-yaw-weighting-and-different-axis-p-gains-in-attitude-control/49217), [Милан](https://re.public.polimi.it/retrieve/abc699ac-6720-416e-b352-dda4b1567629/MARZF01-23.pdf) | Сначала палуба. Курс, в отличие от дронов, у нас важнее хода: корабль, который не поворачивает, пугает сильнее медленного |
| Как решать такую задачу без кругов | [qpOASES: идти от решённой задачи к нужной](https://github.com/coin-or/qpOASES), [блочная смена набора, Schofield](https://skoge.folk.ntnu.no/prost/proceedings/acc08/data/papers/0854.pdf) | Путь. Из 4000 случайных задач он решил все, смена набора — все, кроме двух, Ньютон с поиском вдоль шага — кроме 31 |
| Возврат к горизонту | [ПД на повороте устойчив](https://arxiv.org/pdf/1710.02780), [неявные пружина и затухание, DART](https://dart.readthedocs.io/en/latest/topics/control-theory.html) | Критическое затухание, а сила — для скорости конца подшага |

## Лопасти и паруса Create

Искал 29 декабря 2026, перед аддоном для Create Fly.

**Закон.** Лопасть — вращающееся крыло. Её режут на куски, каждый летит со скоростью ωr, и сила куска — ½ρ·c·S·(ωr)²
([теория элемента лопасти](https://en.wikipedia.org/wiki/Blade_element_theory)); авторы предупреждают, что для точного расчёта она груба, а сравнивать винты годится. Идёт
корабль вперёд — угол к потоку меньше, и на скорости «шаг × обороты» тяги нет: это видно и из [теории идеального винта NASA](https://www1.grc.nasa.gov/beginners-guide-to-aeronautics/propeller-thrust):
F = ½ρA(Vₑ² − V₀²), где струя быстрее встречного потока ровно на столько, на сколько её разогнал винт. Отсюда же, что при той же мощности винт в воде тянет сильнее, чем в
воздухе, в ∛(ρ воды / ρ воздуха) ≈ 9,4 раза, а не в 830.

**Чего боятся игроки.** Больше всего жалоб у Create Aeronautics — на подшипник винта; каждая стала у нас проверкой.

| Жалоба | Что делаем |
|---|---|
| После перезахода крутится, но не тянет, а лопасти не снять: [1029](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1029), [1263](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1263), [972](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/972), [904](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/904), [508](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/508) | Тягу нигде не храним: её каждый раз спрашивают у самого подшипника |
| Источник сломан, а винт крутится и тянет: [357](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/357), [148](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/148) | То же: обороты берутся у вала сейчас |
| Корабль исчез вдали, а паруса висят в небе: [1311](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1311) | Лопасти уходят вместе с кораблём, как рамки и картины |
| Лопасти отваливаются, когда их подшипник сам на чём-то вертится: [76](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/76), [81](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/81) | Едут за подшипником при сборке, расколе и посадке |
| Медная панель с шерстью внутри крутится, но не тянет: [454](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/454) | Паруса считает сам Create, мы берём его список |
| Без Flywheel лопастей не видно: [836](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/836) | Сцена снимает корабль и с ним, и без него |
| Рядом с Lithium падает сервер: [463](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/463) | Проверки идут и с Lithium |
| Подъём растёт линейно, и его чинят [отдельным модом](https://www.modpackindex.com/mod/106338/create-aeronautics-lift-patch) | У нас по закону, с квадратом скорости |

**Не берём:** частиц на каждую лопасть ([403](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/403): от них
вставала игра) и чужого кода. [Create Fly](https://github.com/ZurrTum/Create-Fly) — CC0, но и его код только читали.

## Измерения и поля

Искал 29 декабря 2026, до кода. У Sable каждое измерение описывают датапаком, и самые популярные файлы — [Край без тяжести и воздуха](https://www.curseforge.com/minecraft/data-packs/zero-gravity-end-sable)
и [воздух, который не кончается на высоте 320](https://www.curseforge.com/minecraft/data-packs/create-aeronautics-airpresurefix). У нас: измерение — файлом (тяготение, плотность, разрежение, ветер), и о ком
молчат, там всё обычное. Поле в движках — [функция места и времени](https://docs.rs/proof-engine/0.1.1/proof_engine/vfx/forces); берём так же, а складывает их основа. **Не берём:** маски «на кого
действует» — мод и сам видит, где корабль, — и отдельные объекты-зоны.

## Лента и гусеницы

Искал 29 декабря 2026, до кода.

- **Как делают.** Поверхности дают скорость, а блок стоит: у Box2D это [скорость вдоль касания](https://sources.debian.org/src/python-box2d/2.3.2~dfsg-1/examples/conveyor_belt.py), у PhysX — [желаемая
  скорость в касании](https://forums.developer.nvidia.com/t/contact-modify-target-velocity/37159), Unity [тянет силой](https://docs.unity.com/en-us/engine/6000.3/manual/unity2d/2d-physics/effectors-2d/surface-effector-2d-reference).
  **Берём первое:** скорость ленты — цель трения в самом решателе. Третий закон при этом выходит сам: сколько получил груз, столько отдал корабль.
- **На чём спотыкаются.** На медленной ленте груз [засыпает и встаёт](https://forums.developer.nvidia.com/t/unrealistic-friction-behavior-on-conveyors-at-low-speeds/293739) — у нас того, кого лента везёт, сон не берёт, и это проверка.
  На стыке двух лент груз едет со скоростью той, что [держит больше веса](https://forums.developer.nvidia.com/t/conveyor-simulation/68943): так велит закон Кулона, оставляем.
- **Своё.** Лента огибает блок: скорость грани — `turn × n`. Поэтому верх, торец и низ описаны одним вектором, и гусеница не потребовала ничего нового.

## Механика Create на корабле и груз в баках

Искал 29 декабря 2026. Плохое: сервер и клиент аддона к этому часу уже были написаны по исходникам Create, а балласт — в движке; искать надо было раньше. Жалобы взяты из
заголовков и описаний, причин их авторы мода почти нигде не назвали.

| На что жалуются у Create Aeronautics | Что с этим у нас |
|---|---|
| Поршень или лифт на корабле закидывает стоящего в небо: [1470](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1470), [1350](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1350), [1261](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1261), [211](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/211), [237](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/237), [601](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/601), [839](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/839) | Самая частая. Проверка: корабль летит и накренён, платформа едет, стоящий остаётся на ней |
| В лифт на ходу не войти, толкает в сторону: [145](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/145), [880](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/880) | Проверка: войти с палубы на платформу на ходу |
| Корабль убрали, а постройка осталась в мире: [1422](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1422) | Проверка: после гибели корабля существ-построек не осталось |
| Посылка, упавшая на ленту, исчезает: [1077](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1077), [1273](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1273) | Проверка: вещь и посылка доезжают до конца ленты, число прежнее |
| Размещатель ставит блок по сторонам света, а не по кораблю: [1145](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1145), [594](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/594) | Проверка: бревно ложится вдоль руки на корабле, повёрнутом на 90° |
| Блок, поставленный размещателем в пустоту, висит при корабле ни за что не держась: [413](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/413) | У нас было бы так же: связность проверялась, только когда блок вынимали. Проверять и поставленный без соседей |
| Из сиденья не встать и до рычагов не достать, моб в нём не сидит, вид сзади роняет игру: [856](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/856), [1215](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1215), [115](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/115), [277](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/277) | Проверки: встать, нажать рычаг сидя, посадить моба; вид со стороны — в сцене |
| Плёнки клея не видно: [1096](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1096); внутри движущегося лифта он прозрачен: [948](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/948) | Кадры в сцене |
| Поршень удваивается при сборке: [1126](https://github.com/Creators-of-Aeronautics/Simulated-Project/issues/1126) | Проверка: блоков и вещей после сборки и посадки столько же |

Об окошках на блоках (числа, фильтры) жалоб не нашёл ни там, ни общим поиском: опоры нет, поэтому проверяю сценой с нажатием.

**Груз.** Вода в неполном баке перетекает к опущенному борту, и корабль теряет остойчивость: метацентр опускается на «момент поверхности × плотность / водоизмещение»
([Wärtsilä](https://www.wartsila.com/encyclopedia/term/free-surface-effect)). У прямоугольного бака момент — l·b³/12: у бака 3×3 с водой это 6750 кг·м, то есть 19 см высоты у корабля
в 36 т. От количества воды он не зависит. **Берём:** массу и место по уровню воды, она лежит снизу. **Пока не берём:** перетекание — бак Create не шире трёх блоков; записано в
`limits.md`. О весе баков в других модах источника не нашёл.

## Находки ИИ в математике и счёт на железе

Log спросил 29 декабря 2026, не решил ли кто-нибудь из ИИ загадку, полезную нам. Коротко: теоремы нам ускорения не дают, а приёмы счёта — дают.

| Что | Источник | Нам |
|---|---|---|
| Матрицы 4×4 за 48 умножений | [arXiv 2609.12027](https://arxiv.org/abs/2609.12027) | Нет: ещё 204 действия вместо 112 всего |
| A·Aᵀ за 34 умножения | [arXiv 2511.10786](https://arxiv.org/html/2511.10786) | Нет: 141 сложение против 30. На процессоре сложение стоит столько же, сколько умножение |
| Выпуклые задачи, где набор меняется в одну сторону | [arXiv 2610.07465](https://arxiv.org/abs/2610.07465) | Мысль — да: так устроена раздача тяги |
| Насколько ИИ верить | [arXiv 2612.05075](https://arxiv.org/abs/2612.05075) | Доказательство — проверять, совет — мерить |
| Маленькие разложения Холецкого по несколько штук вперемешку | [Lemaitre, Lacassagne](https://largo.lip6.fr/~lacas/Publications/DASIP16.pdf) | Да: авторы ускорились в 6–9 раз. В очереди сразу после API, биты ответа не меняются |
| Время решает перевозка данных, а не счёт | [CUTh-Solver](https://arxiv.org/pdf/2606.17850), [блоки 3×3 на процессоре](https://www.earthdoc.org/content/papers/10.3997/2214-4609.202637168) | Да: тело занимает 1264 байта, пара касаний 152 — ужать |

## Рисование в API и Create Fly

- **Игра 1.21.11 рисует узлами:** сначала все складывают, что нарисовать, а команды видеокарте даёт она сама. Так же устроены события у соседей:
  [NeoForge](https://docs.neoforged.net/docs/1.21.11/rendering/feature), [Architectury](https://docs.architectury.dev/api/events/client/client-level-render-events). Поэтому наше событие отдаёт
  список узлов, а не буфер, и нарисованное само попадает и к Sodium, и под шейдер-пак.
- **Замысел прочёл Codex.** Взято: своя стопка матриц каждому обработчику, глаз в осях корабля, матрица «от близкого блока» вместо координат двора,
  ровно одно `GONE` на каждое `APPEARED`, запрет менять мир из рисования. Не взято: отдельное событие «перед кадром» — корабль и так весь кадр стоит
  там, где его видно.
- **Create Fly** ([исходники](https://github.com/ZurrTum/Create-Fly), CC0) носит внутри себя Flywheel и Vanillin. Место механизма Flywheel берёт у блока, а для
  движущихся построек у него есть вложения с одной матрицей на всех — в них и лежат механизмы корабля. Другие моды, рисующие сундуки по-своему,
  забирают их у игры так же: [Better Block Entities](https://modrinth.com/mod/better-block-entities/version/1.3.4+mc1.21.11?dep=1).

## Sodium, Iris, Lithium

Читались исходники версий для 1.21.11: [Sodium](https://github.com/CaffeineMC/sodium) 0.8.x, [Iris](https://github.com/IrisShaders/Iris) 1.10.8,
[Lithium](https://github.com/CaffeineMC/lithium) 0.21.4. Sodium — под PolyForm Shield: к нему только подключаемся, его код и шейдеры не берём.

- Sodium 0.8.13 и новее не работает с Iris 1.10.7 и старше: [раз](https://github.com/IrisShaders/Iris/issues/3208), [два](https://github.com/IrisShaders/Iris/issues/3225).
- Sodium забирает у игры весь показ чанков, поэтому собранное чужим модом у него [просто невидимо](https://github.com/Creators-of-Create/Create/issues/10600).
- Как это решали другие: [форк Valkyrien Skies](https://github.com/Eminai-LeoVinci/VS2/releases) ([страница](https://www.curseforge.com/minecraft/mc-mods/valkyrien-skies-2-unofficial))
  рисует корабли программой самого пакета шейдеров; для Sable то же делают отдельные моды — [раз](https://www.curseforge.com/minecraft/mc-mods/sable-new-sodium-compat),
  [два](https://modrinth.com/mod/ssrd), [Veil](https://modrinth.com/mod/iris-veil-compat), [Flywheel](https://modrinth.com/mod/iris-flw-compat/changelog). У нас это внутри мода.
- **Что ломалось у них и проверяется у нас:** тени кораблей (отбросить, принять, самому на себя), светящиеся блоки, качание травы, мобы в свете
  корабельных ламп, соединённые текстуры, непросвечивающее стекло, люки и поршни на ходу, мигание света от скорости, оживлённые текстуры,
  сундуки и таблички, вылет сразу после сборки, туман, пропавшие существа, [Distant Horizons](https://gitlab.com/distant-horizons-team/distant-horizons/-/work_items/541).
- **Эффекты под паками.** Вид — свой, на холсте, а свет на нём — от пака. Так дым DOOM 2016 светят отдельно от рисования: [слайды id Tech 6](https://www.advances.realtimerendering.com/s2016/Siggraph2016_idTech6.pdf),
  [разбор кадра](https://www.adriancourreges.com/blog/2016/09/09/doom-2016-graphics-study/). Кайма у кромок, когда точка холста крупнее точки экрана: [NVIDIA](https://docs.nvidia.com/gameworks/content/gameworkslibrary/graphicssamples/opengl_samples/particleupsamplingsample.htm),
  [по глубине](https://pixelmager.github.io/depth_aware_upsampling/upsampling), [GPU Gems 3](https://developer.nvidia.com/gpugems/GPUGems3/gpugems3_ch23.html). Дым, освещённый с шести сторон: [Unity](https://unity.com/blog/engine-platform/realistic-smoke-with-6-way-lighting-in-vfx-graph),
  [как считать его на лету](https://arxiv.org/html/2604.03748v1).
- Паки смешивают прозрачное в линейном свете, и одна и та же прозрачность там [видна плотнее](https://lomont.org/posts/2023/correctalphagammaforimages/). Порог прозрачности без ступеньки — рассеивание по точкам; у NVIDIA на
  своё [патент US 10417813](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/10417813), его формул не брать.
- Как Iris раскладывает частицы по проходам: [разбор](https://gist.github.com/LaidBackSloth/b95c9543c59ccf70793898372bd1dd82); с чем в паках мучились другие: [Colorwheel](https://modrinth.com/mod/colorwheel), [Iris Veil Compat](https://modrinth.com/mod/iris-veil-compat).
- **Одна команда на все корабли.** Шейдер узнаёт секцию по номеру: [без `gl_DrawID`](https://www.g-truc.net/post-0518.html), [почти без драйвера](https://fr2.slideshare.net/CassEveritt/approaching-zero-driver-overhead). По `gl_VertexID` её
  искать нельзя: [у Intel он отсчитывался иначе](https://lists.freedesktop.org/archives/mesa-dev/2014-June/062043.html).
- **Тающий дым** не рассеивают по точкам, а съедают по его же густоте: сначала края, потом просветы — [выедание по прозрачности](https://vfxdoc.readthedocs.io/en/latest/shaders/alpha-erosion/),
  [у художников эффектов](https://realtimevfx.com/t/unity-particle-alpha-dissolve-shaderforge/1789). Рассеивание оставлено только на кромке, его узор — [последовательность R2](https://blog.demofox.org/2022/02/01/two-low-discrepancy-grids-plus-shaped-sampling-ldg-and-r2-ldg/).
- **Lithium.** Чужого опыта с движущимися кораблями почти нет. Свой официальный способ не ссориться — [закрыть раздел в своём `fabric.mod.json`](https://awesome.ecosyste.ms/projects/github.com%2Fcaffeinemc%2Fmixin-config),
  но тогда игрок теряет его выигрыш везде, а не только у кораблей. Моды, которые перестают тикать дальнее, ломают корабли и у Sable: [LetSableTick](https://www.curseforge.com/minecraft/mc-mods/letsabletick).
- Свет кубов: [как считает его Roblox](https://medium.com/@zeuxcg/the-future-is-bright-updating-lighting-systems-in-roblox-27dcc85cc391). Патенты US 9245376 и US 9582924 — рядом, их приёмов не брать.

## Потоки на занятом процессоре

- Главный поток, рисующий и помощники должны быть одинаково важны, иначе важный ждёт неважного: [Unity, 2025](https://over17.github.io/2025/10/06/job-system-priority-inversion.html). Игра
  ставит потоку сервера 8 из 10, а рождению мира — ничего.
- Чем чаще потоки ждут друг друга, тем дороже один снятый: [фьютексы, 2026](https://arxiv.org/pdf/2612.03917) меряют замедление в 5,6 раза, а если ждать, не уступая
  ядра, — в 58; [LBL](https://CRD.lbl.gov/assets/pubs_presos/ovsub.pdf). У нас так же: «крутиться, не уступая» на Linux вышло почти вдвое медленнее.
- Linux с 6.18 за `sched_yield` забирает [весь отрезок времени](https://lkml.iu.edu/2511.0/08863.html), а короткие отрезки можно [попросить самому](https://docs.kernel.org/6.12/scheduler/sched-eevdf.html).
  Проверено: ни отрезок, ни важность груде почти ничего не дают.
- Windows: [важность](https://learn.microsoft.com/en-us/windows/desktop/ProcThread/scheduling-priorities), [просьба о быстрых ядрах](https://learn.microsoft.com/en-us/windows/win32/api/processthreadsapi/ns-processthreadsapi-thread_power_throttling_state). Вторая дала 68 % против 65, это
  шум: не взята.
- **WSL о Linux здесь врёт:** его ядра раздаёт сама Windows. Планировщик Linux мерить на половине ядер: `taskset -c 0-7`.

## Счёт на видеокарте

- PhysX обещает выигрыш с [нескольких тысяч тел](https://nvidia-omniverse.github.io/PhysX/physx/5.4.0/docs/GPURigidBodies.html); готового порога, где видеокарта обгоняет
  процессор, не нашлось — надо мерить. Свежий взгляд на касания без перебора: [ComFree-Sim](https://arxiv.org/pdf/2603.12185).
- [Патент US 10614541](https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/10614541) — о смешанном счёте на процессоре и видеокарте: его приёмов не брать.

**Замер (28.12.2026): видеокарта физике груды не помощник.** Проходы по груде идут слоями, и каждый слой ждёт прошлого, то есть каждому нужны своя
посылка и барьер. На RTX 5060 такой шаг стоит 1 мкс, сколько бы чисел в нём ни было (до 4096), а в решении тысячи ящиков их 200–600. Выходит
0,2–0,6 мс — столько же, сколько у одного ядра процессора (0,2 мс), и ещё 40 мкс дороги туда и обратно, а после перерыва в тик — 120–180. Решений в
тике десятки, и каждое ждёт прошлого: физика стала бы вдвое-втрое дольше, а процессор разгрузила бы на десятую часть. Перевес придёт с тысячами тел в
одной груде; так же говорит и [PhysX](https://nvidia-omniverse.github.io/PhysX/physx/5.4.0/docs/GPURigidBodies.html), а Jolt, у которого с версии 5.6
[есть счёт на видеокарте](https://raw.githubusercontent.com/jrouwe/JoltPhysics/master/Docs/ReleaseNotes.md), отдаёт ей волосы, а не тела. Да и на
арендованном сервере её нет. Поэтому разгружаем процессор тем, что убавляем саму работу, а не переносим её.

**Счёт по четыре опоры** (SSE2, опоры разложены по слоям) — тоже замер. Одна опора: по одной — 26 нс, по четыре — 11,6 при полных четвёрках, а в
швах они полны наполовину; мимо холостых — 10, если держат три из десяти, как в падающей груде, и 17, если держит половина. Взято последнее: без
`unsafe` и без перекладывания. Вместе они почти ничего не прибавляют: четвёрка, где холосты все четыре, редка.

**Чего этот замер не говорит.** Он снят в пустом мире, где у процессора полно свободных ядер. На живом сервере их занимают рождение мира и чужие
моды, и считать надо не миллисекунды шага, а сколько ядер осталось игре. Поэтому следующий опыт — вся груда на видеокарте, с одним ожиданием за
тик, и замер рядом с рождающимся миром.

- Цена обращений: [arXiv 2604.02344](https://arxiv.org/html/2604.02344v1), [отдельная вычислительная очередь](https://docs.vulkan.org/samples/latest/samples/performance/async_compute/README.html),
  [приоритет очередей](https://docs.vulkan.org/tutorial/latest/Advanced_Vulkan_Compute/08_Asynchronous_Compute/04_queue_priority.html), [ожидание](https://docs.vulkan.org/samples/latest/samples/performance/wait_idle/README.html),
  [память и пересылка](https://docs.vulkan.org/tutorial/latest/ML_Inference/Third_Party_Libraries/08_data_transfer_optimization.html).
- Rust на видеокарте: [rust-gpu 0.11](https://github.com/Rust-GPU/rust-gpu/releases), [LWN, 2026](https://lwn.net/Articles/1095731/),
  [ошибка NVIDIA с FloatControls2](https://forums.developer.nvidia.com/t/vulkan-nocontraction-results-change-when-a-module-declares-floatcontrols2-minimal-repro/389032).
- VectorWare: обычный Rust на видеокарте, где [поток — группа из 32 нитей](https://vectorware.com/blog/threads-on-gpu), а [вектор разложен по
  ним](https://vectorware.com/blog/simd-on-gpu); [против ручного CUDA](https://www.vectorware.com/blog/beating-cuda-with-ordinary-rust/) на 4–18 %
  быстрее (их замер, декабрь 2026). Нам не годится: компилятора в открытом доступе нет, все замеры на NVIDIA, одинаковых битов не обещают, а
  выигрыш — на тысячах независимых кусков. Годится урок про память: хэшу хватило крупных порций и чтения сплошным куском, чтобы вырасти с 76,8 до
  103,3 ГБ/с. Движок написан на обычных потоках, поэтому попробовать, когда компилятор откроют, будет недорого.
- DPX — инструкции NVIDIA «сложить целые и взять меньшее или большее»: [описание](https://developer.nvidia.com/blog/boosting-dynamic-programming-performance-using-nvidia-hopper-gpu-dpx-instructions),
  [замеры](https://arxiv.org/pdf/2501.12084). Для сравнения ДНК и кратчайших путей; нам не нужны: решатель считает дробные, касания ждут памяти и
  ветвлений, а работает это только через CUDA.
- Воксельные тела на видеокарте: [GPU Gems 3, гл. 29](https://developer.nvidia.com/gpugems/GPUGems3/gpugems3_ch29.html), [Unity, 2017](https://discussions.unity.com/t/ive-created-an-open-source-gpu-accelerated-voxel-physics-solver/660960.md),
  [движок Teardown](https://80.lv/articles/see-what-s-new-in-teardown-creator-s-custom-voxel-physics-engine).

## Бедствия

- **Червь.** Образец — [Desert Scourge](https://calamityfables.wiki.gg/wiki/Desert_Scourge) ([наброски художников](https://calamityfables.wiki.gg/wiki/Concept_art)): накормленный мирен, песок шевелится до броска, взрыв вырывает
  куски, у смерти свой порядок. Тело змеи: [разбор](https://sixthgear.itch.io/below/devlog), [Rain World](https://gamedeveloper.com/art/video-animating-i-rain-world-i-and-its-many-squishy-stretchy-creatures),
  [робот с парными мышцами](https://crablab.gatech.edu/pages/publications/pdf/LivingMachines2020%5B3462%5D.pdf), [походка с пределом момента](https://arxiv.org/pdf/1909.11204).
  Плыть в песке лучше всего волной, у которой размах — пятая часть длины: [ящерица-скинк и её робот](https://pmc.ncbi.nlm.nih.gov/articles/PMC3140717).
  Пружины между звеньями разработчики [пробовали и бросали](https://argoms.itch.io/bloodless/devlog/99514/update-6-worms-pt-2): цепь дрожит и рвётся.
- **Метеорит.** [Вход и распад](https://spiral.imperial.ac.uk/bitstream/10044/1/45588/7/Collins_et_al-2017-Meteoritics_%26_Planetary_Science.pdf), [дробление](https://adsabs.harvard.edu/pdf/2005M%26PS...40...35C),
  [Каранкас: кратер 13,5 м](https://aquarid2.physics.uwo.ca/research/infrasound/infra_pub/2008JE003105-final-inprint.pdf), [Челябинск по секундам](https://www.nasa.gov/wp-content/uploads/2015/05/timeline-meteor-descent.pdf),
  [почему сначала тишина](https://hte.si.edu/blog/posts/post_13.html).

## Вода: течь и плеск

Для струи у пробоины и звука воды, очередь ещё не дошла: [расход через дыру](https://eprints.soton.ac.uk/384309/1/OE_20Investigation_20into_20Coefficient_20ACCEPTED.pdf), [ещё](https://mdpi.com/2077-1312/11/6/1175),
[звук жидкости](https://gamma.cs.unc.edu/SoundingLiquids/soundingliquids.pdf), [он же из движения](https://www.cs.cornell.edu/projects/HarmonicFluids/).

## Давление, шар и рука (для порта Аэронавтики)

Читал 29 декабря 2026. [Описание измерений Sable](https://github.com/ryanhcode/sable/blob/main/wiki/Dimension%20Physics%20Data.md): давление у моря — 1, выше падает
по экспоненте на 0,4 % за блок, а на высоте 320 обрывается в ноль; обрыв игроки [убирают датапаком](https://www.curseforge.com/minecraft/data-packs/create-aeronautics-airpresurefix).
**Берём:** такое же падение, но только в порте, его файлом измерений (`thinning: 0.004`), и без обрыва. У самой основы воздух прежний, настоящий. Винты, шар и
сопротивление считаются по одному и тому же воздуху, поэтому потолок у каждого корабля свой.

**Сила раз в тик и опоздание.** Жёсткая пружина, посчитанная модом по месту корабля, держит, пока движок не отстал на тик; отстал — раскачивает: сила приходит к уже
другому месту. Посох из-за этого в половине прогонов уводил плот на 11 блоков. Поэтому в API есть рука, `Body.lead`: мод говорит цель, а скорость держат моторы внутри
шага. Мягким силам — магнитам, пружинам — хватает поделить себя на «единицу плюс то, что сделает за тик», как в неявной схеме.
