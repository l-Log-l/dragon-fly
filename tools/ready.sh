#!/usr/bin/env bash
# Проверка готового jar на настоящем Linux: сервер со всеми проверками, обычный запуск клиента и названные сцены.
# Готовый мод живёт с другими именами Minecraft, чем при разработке, поэтому перед отдачей сборки проверяют именно его.
#
#   bash tools/natives.sh                                  движок под Linux
#   bash tools/gradle.sh remapJar remapGametestJar         сам jar и проверки к нему
#   bash tools/ready.sh [show water…]                      проверка; код — сколько упало
#
# ADD=чужой.jar — вместе с чужим модом; JUST=1 — только названные сцены; save.1 save.2 — одна и та же сцена дважды.
#
# Нужны WSL, а в нём openjdk-21-jre-headless, xvfb, xauth, libgl1-mesa-dri, libglx-mesa0, python3. Всё своё лежит в ~/dragonfly-ready.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- env "ADD=${ADD:-}" "JUST=${JUST:-}" bash "/mnt$here/ready.sh" "$@"
fi
root=$(cd "$(dirname "$0")/.." && pwd)
home=$HOME/dragonfly-ready
minecraft=$(sed -n 's/^minecraft_version=//p' "$root/mod/gradle.properties")
loader=$(sed -n 's/^loader_version=//p' "$root/mod/gradle.properties")
version=$(sed -n 's/^version=//p' "$root/mod/gradle.properties")
loom=$root/.cache/gradle/caches/fabric-loom
api=$root/.cache/gradle/caches/modules-2/files-2.1/net.fabricmc.fabric-api
export LIBGL_ALWAYS_SOFTWARE=1
# звуковой карты здесь нет: пусть OpenAL играет в никуда, иначе игра не заводит звук совсем
export ALSOFT_DRIVERS=null
unset WAYLAND_DISPLAY

# модуль Fabric из кэша Gradle
module() { find "$api/$1" -name "*.jar" ! -name "*-sources.jar" | sort -V | tail -1; }

# mods ПАПКА [проверки] — чистая папка игры с готовым модом
mods() {
  rm -rf "$1" && mkdir -p "$1/mods"
  cp "$root/mod/build/libs/dragonfly-$version.jar" "$(module fabric-api)" ${ADD:-} "$1/mods/"
  if [ -n "${2:-}" ]; then
    cp "$root/mod/build/devlibs/dragonfly-$version-gametest.jar" "$(module fabric-client-gametest-api-v1)" "$1/mods/"
    python3 "$root/tools/ready.py" gametest "$(module fabric-gametest-api-v1)" "$1/mods/gametest-api.jar"
  fi
}

server() {
  local at=$home/server
  mods "$at/run" tests
  rm "$at"/run/mods/fabric-client-gametest-api-*
  if [ ! -f "$at/$minecraft-$loader.jar" ]; then
    local installer
    installer=$(curl -fsS https://meta.fabricmc.net/v2/versions/installer | python3 -c 'import json, sys; print(next(v["version"] for v in json.load(sys.stdin) if v["stable"]))')
    curl -fsSL -o "$at/$minecraft-$loader.jar" "https://meta.fabricmc.net/v2/versions/loader/$minecraft/$loader/$installer/server/jar"
  fi
  cd "$at/run"
  echo eula=true > eula.txt
  # игру и библиотеки установщик качает один раз
  mkdir -p ../libraries ../versions ../.fabric && ln -s ../libraries ../versions ../.fabric .
  local code=0
  timeout 170 java -Xmx3G -Dfabric-api.gametest -jar "../$minecraft-$loader.jar" nogui > "$home/server.log" 2>&1 || code=$?
  echo "сервер: код $code"
  grep -E "required tests|   - dragonfly-test|unexpected exception|Incompatible|incompatible with" -A1 "$home/server.log" | cut -c1-400 | head -30 || true
  [ "$code" = 0 ]
}

# client ИМЯ СЕКУНД [сцена] — без сцены это обычный запуск, как у игрока: до главного меню
client() {
  local at=$home/client run=$home/client/$1 code=0 start=$SECONDS
  mods "$run" "${3:-}"
  cd "$run" && mkdir natives
  # библиотеки каждый распаковывает к себе: в общей папке два клиента мешали бы друг другу
  timeout "$2" xvfb-run -a -s "-screen 0 1280x800x24" java -Xmx3G "-Dorg.lwjgl.system.SharedLibraryExtractPath=$run/natives" ${3:+-Dfabric.client.gametest "-Ddragonfly.tests=$3"} \
    $([ "${3:-}" != lag ] || echo -Dfabric.client.gametest.disableNetworkSynchronizer=true) \
    -cp "$(cat "$at/classpath")" net.fabricmc.loader.impl.launch.knot.KnotClient --username Tester --version "$minecraft" --gameDir "$run" \
    --assetsDir "$loom/assets" --assetIndex "$(basename "$loom"/assets/indexes/"$minecraft"-*.json .json)" \
    --accessToken 0 --uuid 00000000-0000-0000-0000-000000000001 --versionType release > "$home/client-$1.log" 2>&1 || code=$?
  local told=$code
  if [ -z "${3:-}" ] && [ $code = 124 ] && grep -q "textures/atlas/blocks.png-atlas" "$home/client-$1.log"; then code=0 told="0, дошёл до меню"; fi
  echo "$1: код $told за $((SECONDS - start)) с"
  grep -E "Incompatible|incompatible with|AssertionError|Game crashed|Couldn't compile|^java\..*(Exception|Error)" "$home/client-$1.log" | grep -v OpenAL | cut -c1-300 | head -8 || true
  # не каждая сцена снимает кадры
  [ ! -d screenshots ] || { rm -rf "$root/.cache/out/ready-$1" && cp -r screenshots "$root/.cache/out/ready-$1"; }
  [ "$code" = 0 ]
}

# ждёт всё запущенное и считает упавшее
failed=0 runs=()
gather() {
  for run in "${runs[@]}"; do wait "$run" || failed=$((failed + 1)); done
  runs=()
}

mkdir -p "$home/server" "$home/client"
python3 "$root/tools/ready.py" client "$loom/$minecraft" "$loader" "$home/client"
if [ -z "${JUST:-}" ]; then
  server & runs+=($!)
  client plain 45 & runs+=($!)
  gather
fi
# сцены — по три: каждой нужно 3 ГБ и четыре ядра
while [ $# -gt 0 ]; do
  for scene in "${@:1:3}"; do client "$scene" 200 "${scene%%.*}" & runs+=($!); done
  gather
  shift $(($# < 3 ? $# : 3))
done
exit $failed
