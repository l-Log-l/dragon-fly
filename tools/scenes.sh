#!/usr/bin/env bash
# Проверки с невидимым окном, все названные сразу: tools/scenes.sh board dock. Больше трёх за раз не пускать: каждой нужно 3 ГБ.
# Кадры — в mod/build/run/clientGameTest-СЦЕНА/screenshots, журналы — в .cache/out/client-СЦЕНА.log.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
one() {
	timeout 170 bash tools/gradle.sh runClientGameTest "-Pshow=$1" > ".cache/out/client-$1.log" 2>&1
	echo "$1: код $?"
	grep -E "error:|AssertionError|MixinApply|InvalidInjection|НА ПАЛУБЕ|РАСКОЛ|УДАРЫ|СОХРАНЕНИЕ|ПРИЧАЛ|СВЕТ|ВОДА|ДОЖДЬ|ДОМ|РЕЛЬСЫ|ПАДЕНИЕ|ЗАСТРЯЛО|Exception" ".cache/out/client-$1.log" | grep -v Realms | cut -c1-400 | head -8
}
for scene in "$@"; do
	one "$scene" &
done
wait
