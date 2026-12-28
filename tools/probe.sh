#!/usr/bin/env bash
# Заводится ли Dragon Fly у чужого автора: tools/probe.sh — с нынешней сборкой, tools/probe.sh 2.0.0-alpha.9 — с тем, что уже отдано по сети.
# Аддон лежит в tools/probe и знает о нас одну строку в build.gradle. Имена игры в его среде другие, чем в готовом моде, поэтому туда и смотрим.
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"
export GRADLE_USER_HOME=$engine_native/.cache/gradle
cd "$engine_root"
out=.cache/out/probe
mkdir -p .cache/out
if [ -n "${1:-}" ]; then
  version=$1 maven=https://l-log-l.github.io/dragon-fly/maven net=
else
  version=$(sed -n 's/^version=//p' mod/gradle.properties) maven=$engine_native/.cache/maven-try net=--offline
  rm -rf .cache/maven-try
  bash tools/gradle.sh :publishDragonflyPublicationToPagesRepository "-Pmaven=$maven" > $out-build.txt 2>&1 || { tail -30 $out-build.txt; exit 1; }
  # Loom помнит переведённый файл по его номеру, а номер у нынешней сборки всегда один
  rm -rf tools/probe/.gradle tools/probe/build
fi
run() { mod/gradlew -p tools/probe $net --console=plain "-Pmaven=$maven" "-Pdragonfly=$version" "$@"; }
run classes > $out-classes.txt 2>&1 || { grep -E "error|What went wrong" -A4 $out-classes.txt | head -30; exit 1; }
mkdir -p tools/probe/build/run/server
echo eula=true > tools/probe/build/run/server/eula.txt
printf 'server-port=25791\nonline-mode=false\nlevel-type=minecraft\\:flat\nview-distance=4\nsimulation-distance=4\n' > tools/probe/build/run/server/server.properties
code=0
for side in server client; do
  run run${side^} > $out-$side.txt 2>&1
  grep "ПРОБА" $out-$side.txt | grep -v "НЕ ВЫШЛО" || { code=1; grep -E "ПРОБА|Caused by|InjectionError|What went wrong" -A3 $out-$side.txt | cut -c1-600 | head -20; }
done
[ -n "$net" ] && rm -rf .cache/maven-try
exit $code
