#!/usr/bin/env bash
# Проверки с невидимым окном: tools/scenes.sh board dock. Сколько ни назови, разом идут три (MOST=3): каждой нужно 3 ГБ.
#   light+sodium, light+iris   с Sodium; с Sodium и Iris без шейдер-пака. Всем сразу моды зовёт WITH=lithium
#   light@probe                с шейдер-паком, а с его настройкой — light@probe:VIEW=1 (см. tools/gradle.sh): Sodium и Iris позовёт сам
#   :create, :cookbook@bsl     сцены аддонов из addons
#   all, all+sodium, all@bsl   все сцены, какие есть
# Кадры — в mod/build/run/clientGameTest-СЦЕНА/screenshots (у аддона — в его build), журналы — в .cache/out/client-СЦЕНА.log. Код — сколько сцен упало.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
all=${WITH:-}
every="glue wave room show board hands part blow save late back dock light water rain home rails crash fling grip carry net lag quake dust crumbs places kinds rope draw menu :create :cookbook"
scenes=()
for name in "$@"; do
	case $name in
		all*) for scene in $every; do scenes+=("$scene${name#all}"); done ;;
		*) scenes+=("$name") ;;
	esac
done
mods() {
	case $1 in
		*@* | *+iris) echo sodium,iris ;;
		*+*) echo "${1#*+}" ;;
		*) echo "$all" ;;
	esac
}
journal() { echo ".cache/out/client-${1//[^a-zA-Z0-9_@+-]/_}.log"; }
one() {
	local code=0 log=$(journal "$1") name=${1%%[@+]*} addon=
	case $name in :*) addon=$name name= ;; esac
	(
		case $1 in *@*) export PACK=${1#*@} ;; esac
		timeout 240 bash tools/gradle.sh "$addon:runClientGameTest" "-Pshow=$name" "-Pscene=$1"
	) > "$log" 2>&1 || code=$?
	# предупреждение нашего мода — тоже неудача: например, движок пропустил приказ. Нарочно его путает только сцена back
	# (а Flywheel всегда говорит, что с шейдер-паком рисовать не берётся)
	ours() { grep -aE "(WARN|ERROR)\] \((dragonfly/|flywheel)" "$log" | grep -vE "backend fell back|$([ "${1%%[@+]*}" = back ] && echo "о кораблях заново: Remove" || echo ^$)"; }
	if [ $code = 0 ] && ours "$1" > /dev/null; then code=3; fi
	echo "$1: код $code"
	ours "$1" | sed -E 's/^\[[^]]*\] //' | sort | uniq -c | sort -rn | cut -c1-300 | head -5
	grep -aE "error:|AssertionError|MixinApply|InvalidInjection|НА ПАЛУБЕ|РАСКОЛ|УДАРЫ|СОХРАНЕНИЕ|ПРИЧАЛ|СВЕТ|ВОДА|ДОЖДЬ|ДОМ|КОМНАТА|РЕЛЬСЫ|КЛЕЙ|ГРАВИ-ПУШКА|ВОЛНА|ПАДЕНИЕ|ГРОХОТ|ПЫЛЬ|ОПОЗДАНИЕ|СЕТЬ|ЗАСТРЯЛО|ВИДЫ|ВЕРЁВКА|РИСОВАНИЕ|МЕХАНИЗМЫ|КНИГА|НА ВИД|ДРАЙВЕР|Exception" "$log" | grep -vE "Realms|Unknown variable|NoSuchFileException.*config|\[STDERR\]: \s*at " | cut -c1-400 | head -8
	[ $code = 0 ]
}
# Ждёт, пока Gradle этой сцены настроится. Двое разом спорят за замок Loom: один прочтёт его недописанным, сочтёт брошенным и возьмётся
# перестраивать кэш, который открыт у остальных.
settled() {
	for _ in $(seq 150); do
		if grep -qsE "^(> Task|BUILD)" "$(journal "$1")" || ! kill -0 "$2" 2> /dev/null; then return; fi
		sleep 0.4
	done
}
failed=0 running=0
# Ждёт, пока закончится любая из тех, что идут.
next() {
	wait -n || failed=$((failed + 1))
	running=$((running - 1))
}
# Правки доступа чужих модов Loom вносит в сам Minecraft, и классы под них выходят другие: разные наборы модов идут по очереди. А внутри набора
# сборка одна на всех: каждая сцена — свой Gradle, и несколько разом мешали бы друг другу писать в одну папку.
for set in $(for scene in "${scenes[@]}"; do echo "-$(mods "$scene")"; done | sort -u); do
	export WITH=${set#-}
	if ! bash tools/gradle.sh gametestClasses > .cache/out/client-build.log 2>&1; then
		echo "сборка: код 1"
		grep -E "error:|FAILED|went wrong" -A3 .cache/out/client-build.log | cut -c1-400 | head -20
		exit 1
	fi
	for scene in "${scenes[@]}"; do
		[ "-$(mods "$scene")" = "$set" ] || continue
		[ $running -lt "${MOST:-3}" ] || next
		rm -f "$(journal "$scene")"
		one "$scene" &
		running=$((running + 1))
		settled "$scene" $!
	done
	while [ $running -gt 0 ]; do next; done
done
exit $failed
