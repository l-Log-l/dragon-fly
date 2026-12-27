#!/usr/bin/env bash
# Проверки с невидимым окном, все названные сразу: tools/scenes.sh board dock. Больше трёх за раз не пускать: каждой нужно 3 ГБ.
# Кадры — в mod/build/run/clientGameTest-СЦЕНА/screenshots, журналы — в .cache/out/client-СЦЕНА.log. Код — сколько сцен упало.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
one() {
	local code=0
	timeout 170 bash tools/gradle.sh runClientGameTest "-Pshow=$1" > ".cache/out/client-$1.log" 2>&1 || code=$?
	echo "$1: код $code"
	grep -E "error:|AssertionError|MixinApply|InvalidInjection|НА ПАЛУБЕ|РАСКОЛ|УДАРЫ|СОХРАНЕНИЕ|ПРИЧАЛ|СВЕТ|ВОДА|ДОЖДЬ|ДОМ|КОМНАТА|РЕЛЬСЫ|КЛЕЙ|ГРАВИ-ПУШКА|ВОЛНА|ПАДЕНИЕ|ГРОХОТ|ПЫЛЬ|ОПОЗДАНИЕ|СЕТЬ|ЗАСТРЯЛО|ВИДЫ|Exception" ".cache/out/client-$1.log" | grep -v Realms | cut -c1-400 | head -8
	[ $code = 0 ]
}
# сборка одна на всех: каждая сцена — свой Gradle, и несколько разом мешали бы друг другу писать в одну папку
if ! bash tools/gradle.sh gametestClasses > .cache/out/client-build.log 2>&1; then
	echo "сборка: код 1"
	grep -E "error:|FAILED|went wrong" -A3 .cache/out/client-build.log | cut -c1-400 | head -20
	exit 1
fi
runs=() failed=0
for scene in "$@"; do
	one "$scene" &
	runs+=($!)
done
for run in "${runs[@]}"; do
	wait "$run" || failed=$((failed + 1))
done
exit $failed
