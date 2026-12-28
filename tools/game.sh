#!/usr/bin/env bash
# Серверные проверки: tools/game.sh ['имя_*'] [сколько строк ответа показать]. Журнал — .cache/out/server.log.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
code=0
timeout 170 bash tools/gradle.sh :runGameTest ${1:+-Ponly="$1"} > .cache/out/server.log 2>&1 || code=$?
# предупреждение нашего мода — тоже неудача: например, движок пропустил приказ
ours() { grep -E "(WARN|ERROR)\] \(dragonfly/" .cache/out/server.log; }
if [ $code = 0 ] && ours > /dev/null; then code=3; fi
echo "сервер: код $code"
ours | sed -E 's/^\[[^]]*\] //' | sort | uniq -c | sort -rn | cut -c1-300 | head -5
grep -E "error:|FAILURE|required tests|failed at|failed on|MixinApply|InjectionError|InvalidInjection|Caused by|at knot//dev" -A1 .cache/out/server.log | grep -v "^--" | cut -c1-420 | head -"${2:-40}"
exit $code
