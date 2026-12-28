#!/usr/bin/env bash
# Серверные проверки: tools/game.sh [:аддон] ['имя_*'] [сколько строк ответа показать]. Журнал — .cache/out/server.log, у аддона — server-аддон.log.
cd "$(dirname "$0")/.."
mkdir -p .cache/out
code=0 addon=
case ${1:-} in :*) addon=$1; shift ;; esac
log=.cache/out/server${addon:+-${addon#:}}.log
timeout 170 bash tools/gradle.sh "$addon:runGameTest" ${1:+-Ponly="$1"} > "$log" 2>&1 || code=$?
# предупреждение нашего мода — тоже неудача: например, движок пропустил приказ
ours() { grep -E "(WARN|ERROR)\] \(dragonfly" "$log"; }
if [ $code = 0 ] && ours > /dev/null; then code=3; fi
echo "сервер${addon:+ $addon}: код $code"
ours | sed -E 's/^\[[^]]*\] //' | sort | uniq -c | sort -rn | cut -c1-300 | head -5
grep -E "error:|FAILURE|required tests|failed at|failed on|MixinApply|InjectionError|InvalidInjection|Caused by|at knot//dev" -A1 "$log" | grep -v "^--" | cut -c1-420 | head -"${2:-40}"
exit $code
