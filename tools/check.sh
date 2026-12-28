#!/usr/bin/env bash
# Проверки мода разом: tools/check.sh [сцены…]. Сначала одна сборка на всех — иначе они собирали бы одно и то же наперегонки, — потом
# сервер, рецепты книги, мост к движку и названные сцены. Все сцены — тройками: show board hands, part blow save, dock light water, rain.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
if ! timeout 170 bash tools/gradle.sh compileGametestJava compileTestJava > .cache/out/compile.log 2>&1; then
	grep -E "error:|FAILURE" -A3 .cache/out/compile.log | cut -c1-260 | head -40
	exit 1
fi
python -X utf8 tools/api.py || exit 1
python -X utf8 tools/recipes.py --check || exit 1
(bash tools/game.sh; bash tools/game.sh :cookbook) &
(timeout 170 bash tools/gradle.sh test > .cache/out/unit.log 2>&1; echo "мост: код $?"; grep -E "FAILED|Error:" -A3 .cache/out/unit.log | head -20) &
[ $# -gt 0 ] && bash tools/scenes.sh "$@" &
wait
