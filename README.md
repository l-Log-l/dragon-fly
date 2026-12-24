# Dragon Fly Engine

Физический движок для блочных конструкций Minecraft и новый мод на нём. Пишется с нуля: без Rapier, без кода Sable и
старого Dragon Fly.

| Папка | Что внутри |
|---|---|
| `crates/kernel` | Целочисленное ядро: координаты, повороты, секции 16³, формы блоков, масса, поиск касаний |
| `crates/solver` | Решатель: скорости всех тел группы сразу, законы для проверки ответа |
| `crates/world` | Мир: тела, рельеф, группы, подшаги, шарниры, вода, существа, сон, снимок |
| `crates/bridge` | Библиотека движка для Java: протокол, миры, шаг в фоне, запись последних секунд |
| `crates/loader` | Библиотека, которую грузит сама Java: открывает и закрывает движок на ходу |
| `mod` | Новый мод |
| `rattle` | Контракты и доказательства ядра на Rattle |
| `tools` | Окружение, проверки одной командой, сборка Rattle и доказательства |
| `docs` | Проект, решения, ограничения |

## Собрать и проверить

```bash
source tools/env.sh
cargo test                                            # все тесты, секунды
cargo run --release -q -p world --example speed       # замер шага: корабли, куча, машины, вода
cargo run -q -p bridge --bin java                     # классы протокола для мода
cargo run --release -q -p bridge --bin replay -- ФАЙЛ # повтор записи из игры
bash tools/gradle.sh runClient                        # игра с модом
bash tools/check.sh                                   # проверки мода в игре
bash tools/ready.sh                                   # проверка готового jar на Linux, см. docs/versions.md
bash tools/rattle/prove.sh                            # доказательства ядра
```

Rattle нужен только для доказательств и живёт в WSL. Движок без него собирается и работает.

## Что читать

- [Замысел и порядок работ](docs/plan.md)
- [Касания](docs/contacts.md), [решатель](docs/solver.md), [мир и шаг](docs/world.md)
- [Мост к Java](docs/bridge.md), [связь с Minecraft](docs/minecraft.md)
- [Контракты](docs/contracts.md)
- [Ограничения и упрощения](docs/limits.md)
- [Сборки](docs/versions.md)
- [TODO](docs/todo.md)
