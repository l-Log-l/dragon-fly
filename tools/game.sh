#!/usr/bin/env bash
# Серверные проверки: tools/game.sh ['имя_*'] [сколько строк ответа показать]. Журнал — .cache/out/server.log.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
code=0
timeout 170 bash tools/gradle.sh runGameTest ${1:+-Ponly="$1"} > .cache/out/server.log 2>&1 || code=$?
echo "сервер: код $code"
grep -E "error:|FAILURE|required tests|failed at|failed on|MixinApply|InjectionError|InvalidInjection|Caused by|at knot//dev" -A1 .cache/out/server.log | grep -v "^--" | cut -c1-420 | head -"${2:-40}"
exit $code
