#!/usr/bin/env bash
# Часть серверных проверок мода, около 20 с: tools/part.sh '*имя*' [строк]. Имена вида dragonfly-test:wreck_test_a_protected_block_stands.
# Журнал — .cache/shot2/.cache/out/server.log.
cd "$(dirname "$0")/.."
name=$(echo "$1" | tr -cd 'a-z_')
SHOT=${SHOT:-shot2} bash tools/shot.sh bash tools/game.sh "$1" "${2:-60}" > ".cache/out/part-$name.txt" 2>&1
head -1 ".cache/out/part-$name.txt" | sed "s/^/$1 — /"
grep -hE "failed at|passed|error:|required tests|InjectionError|MixinApply" ".cache/${SHOT:-shot2}/.cache/out/server.log" | cut -c1-300 | sort -u | head -30
