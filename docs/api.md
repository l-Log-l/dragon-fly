# API

Для тех, кто пишет аддон. Открыто то, что лежит в `dev.dragonfly.api`; всё остальное — нутро, оно меняется без предупреждения. Пока номер сборки —
альфа, может измениться и API, но об этом будет сказано в заметках к ней.

Подключить: файл сборки — в `libs`, а в `build.gradle` — `modImplementation files("libs/dragonfly-….jar")`. В `fabric.mod.json` — `"depends": { "dragonfly": "…" }`.

## Настройки

Страница в настройках Dragon Fly — своя у каждого мода. Описать её — несколько строк; переключатель, ползунок, подсказка, замок у того, кому менять
нельзя, сохранение, сеть и запись в журнал сервера уже готовы.

```java
public final class WormSettings {
	private static final SettingsPage PAGE = SettingsPage.create(Identifier.fromNamespaceAndPath("disasters", "worm"), Items.BONE);
	public static final Setting<Double> ROAR = PAGE.player().part("roar", 1);
	public static final Setting<Boolean> WORMS = PAGE.world().toggle("worms", true);
	public static final Setting<Integer> METEORS = PAGE.world().number("meteors", 3, 0, 20);

	public static void init() {
	}
}
```

`WormSettings.init()` зовут из `onInitialize`, общего для игрока и сервера: позже реестры закрыты. Прочесть — `WormSettings.WORMS.get()`: это поле в памяти,
спрашивать можно хоть каждый тик. Узнать о перемене — `METEORS.then(count -> …)`.

| Полка | Чья настройка | Кто меняет | Где лежит |
|---|---|---|---|
| `player()` | у каждого игрока своя | он сам, и в главном меню | `config/МОД.properties` |
| `world()` | одна на мир | операторы | настоящее правило игры: есть в `/gamerule` и на экране создания мира |
| `server()` | свойство машины | администратор | `config/МОД-server.properties` |

| Что на полке | Как выглядит |
|---|---|
| `toggle(имя, обычно)` | переключатель |
| `number(имя, обычно, от, до)` | груз на верёвке; точное число можно вписать |
| `part(имя, обычно)` | то же, доля от 0 до 1, видна в процентах |
| `choice(имя, обычно)` | значения перечисления — в ряд |

Названия — в языковых файлах. Без них настройка работает, но подписана ключом.

| Ключ | Что это |
|---|---|
| `settings.disasters.worm`, `….description` | страница и слова под её названием |
| `settings.disasters.worm.ИМЯ` | заголовок, который ставит `heading("ИМЯ")` |
| `setting.disasters.roar`, `….description` | настройка игрока или сервера и пояснение |
| `gamerule.disasters.worms`, `….description` | настройка мира |
| `….value`, `….value.0`, `….value.имя` | как показать число (`%s`), одно особое число, значение перечисления |
