#!/usr/bin/env bash
# Проверка готового jar на настоящем Linux: сервер со всеми проверками, обычный запуск клиента и названные сцены.
# Готовый мод живёт с другими именами Minecraft, чем при разработке, поэтому перед отдачей сборки проверяют именно его.
#
#   bash tools/natives.sh                                  движок под Linux
#   bash tools/gradle.sh remapJar remapGametestJar guests  сам jar, проверки к нему и моды, с которыми он дружит
#   bash tools/ready.sh [show water…]                      проверка; код — сколько упало
#
# show+sodium, show+iris, light@probe, :create — как в tools/scenes.sh; WITH=sodium,iris,lithium — эти моды всем, и серверу, и обычному запуску.
# ADD=чужой.jar — вместе с чужим модом; JUST=1 — только названные сцены; save.1 save.2 — одна и та же сцена дважды.
# JUST=plain — только обычный запуск до меню, со временем про запас: рядом с игрой Log 45 секунд ему мало.
# TIMES=9 — только сервер, девять раз, по три сразу: так ловят то, что падает не всегда. Журналы — server-1.log, server-2.log…
#
# Нужны WSL, а в нём openjdk-21-jre-headless, xvfb, xauth, libgl1-mesa-dri, libglx-mesa0, python3. Всё своё лежит в ~/dragonfly-ready.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- env "ADD=${ADD:-}" "JUST=${JUST:-}" "WITH=${WITH:-}" "TIMES=${TIMES:-}" bash "/mnt$here/ready.sh" "$@"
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

# mods ПАПКА СПИСОК [проверки] — чистая папка игры с готовым модом и теми, кто в списке. Проверки — самого мода или, с двоеточием, аддона
mods() {
  rm -rf "$1" && mkdir -p "$1/mods"
  cp "$root/mod/build/libs/dragonfly-$version.jar" "$(module fabric-api)" ${ADD:-} "$1/mods/"
  local guest
  for guest in ${2//,/ }; do cp "$root/mod/build/guests/$guest.jar" "$1/mods/"; done
  local from=$root/mod tests=dragonfly
  case ${3:-} in
    :*)
      from=$root/addons/${3#:} tests=dragonfly-${3#:}
      find "$from/build/guests" -name '*.jar' -exec cp {} "$1/mods/" \; 2>/dev/null || true
      # аддон, который не вложен в сам мод, приходит отдельным файлом
      grep -q "META-INF/jars/$tests-" "$root/mod/build/libs/dragonfly-$version.jar" || cp "$from/build/libs/$tests-$version.jar" "$1/mods/"
      ;;
  esac
  if [ -n "${3:-}" ]; then
    cp "$from/build/devlibs/$tests-$version-gametest.jar" "$(module fabric-client-gametest-api-v1)" "$1/mods/"
    python3 "$root/tools/ready.py" gametest "$(module fabric-gametest-api-v1)" "$1/mods/gametest-api.jar"
  fi
}

# guests СЦЕНА — каких модов она просит
guests() {
  case $1 in
    *@* | *+iris) echo "${WITH:-},sodium,iris" ;;
    *+*) echo "${WITH:-},${1#*+}" ;;
    *) echo "${WITH:-}" ;;
  esac
}

# pack ПАПКА ИМЯ[:НАСТРОЙКА=ЧИСЛО,…] — шейдер-пак, выбранный так, как его выбрал бы игрок
pack() {
  local name=${2%%:*} from
  for from in "$root/mod/src/gametest/packs/$name" "$root/.cache/packs/$name" "$root/.cache/packs/$name.zip"; do [ ! -e "$from" ] || break; done
  mkdir -p "$1/shaderpacks" "$1/config"
  cp -r "$from" "$1/shaderpacks/"
  printf 'shaderPack=%s\nenableShaders=true\ndisableUpdateMessage=true\nmaxShadowRenderDistance=32\n' "$(basename "$from")" > "$1/config/iris.properties"
  [ "$name" = "$2" ] || tr , '\n' <<< "${2#*:}" > "$1/shaderpacks/$(basename "$from").txt"
}

# server [НОМЕР] — сервер со всеми проверками; под номером — в своей папке, и несколько идут разом
server() {
  local at=$home/server run=$home/server/run${1:-} log=$home/server${1:+-$1}.log
  mods "$run" "${WITH:-}" tests
  rm "$run"/mods/fabric-client-gametest-api-*
  if [ ! -f "$at/$minecraft-$loader.jar" ]; then
    local installer
    installer=$(curl -fsS https://meta.fabricmc.net/v2/versions/installer | python3 -c 'import json, sys; print(next(v["version"] for v in json.load(sys.stdin) if v["stable"]))')
    curl -fsSL -o "$at/$minecraft-$loader.jar" "https://meta.fabricmc.net/v2/versions/loader/$minecraft/$loader/$installer/server/jar"
  fi
  cd "$run"
  echo eula=true > eula.txt
  # игру и библиотеки установщик качает один раз
  mkdir -p ../libraries ../versions ../.fabric && ln -s ../libraries ../versions ../.fabric .
  local code=0
  timeout 170 java -Xmx3G -Dfabric-api.gametest -jar "../$minecraft-$loader.jar" nogui > "$log" 2>&1 || code=$?
  echo "сервер${1:+ $1}: код $code"
  grep -E "required tests|   - dragonfly-test|unexpected exception|Incompatible|incompatible with" -A1 "$log" | cut -c1-400 | head -30 || true
  [ "$code" = 0 ]
}

# client ИМЯ СЕКУНД [сцена] — без сцены это обычный запуск, как у игрока: до главного меню
client() {
  local name=${1//[^a-zA-Z0-9_.@+-]/_} code=0 start=$SECONDS look=
  local at=$home/client run=$home/client/$name
  mods "$run" "$(guests "$1")" "${3:-}"
  case $1 in *@*) look=${1#*@} && pack "$run" "$look" ;; esac
  cd "$run" && mkdir natives
  # некоторые сцены поднимают рядом настоящий сервер, а без этого согласия он не запустится
  echo eula=true > eula.txt
  # библиотеки каждый распаковывает к себе: в общей папке два клиента мешали бы друг другу
  timeout "$2" xvfb-run -a -s "-screen 0 1280x800x24" java -Xmx3G "-Dorg.lwjgl.system.SharedLibraryExtractPath=$run/natives" ${3:+-Dfabric.client.gametest "-Ddragonfly.tests=$3" "-Ddragonfly.pack=$look" -DMC_DEBUG_ENABLED=true -DMC_DEBUG_SYNCHRONOUS_GL_LOGS=true} \
    $([ "${3:-}" != lag ] || echo -Dfabric.client.gametest.disableNetworkSynchronizer=true) \
    -cp "$(cat "$at/classpath")" net.fabricmc.loader.impl.launch.knot.KnotClient --username Tester --version "$minecraft" --gameDir "$run" \
    --assetsDir "$loom/assets" --assetIndex "$(basename "$loom"/assets/indexes/"$minecraft"-*.json .json)" \
    --accessToken 0 --uuid 00000000-0000-0000-0000-000000000001 --versionType release > "$home/client-$name.log" 2>&1 || code=$?
  local told=$code
  if [ -z "${3:-}" ] && [ $code = 124 ] && grep -q "textures/atlas/blocks.png-atlas" "$home/client-$name.log"; then code=0 told="0, дошёл до меню"; fi
  echo "$1: код $told за $((SECONDS - start)) с"
  grep -E "Incompatible|incompatible with|AssertionError|Game crashed|Couldn't compile|НА ВИД|ДРАЙВЕР|^java\..*(Exception|Error)" "$home/client-$name.log" | grep -vE "OpenAL|lspci" | cut -c1-300 | head -8 || true
  # не каждая сцена снимает кадры
  [ ! -d screenshots ] || { rm -rf "$root/.cache/out/ready-$name" && cp -r screenshots "$root/.cache/out/ready-$name"; }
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
for ((n = 1; n <= ${TIMES:-0}; n++)); do
  server "$n" & runs+=($!)
  [ $((n % 3)) != 0 ] || gather
done
if [ -n "${TIMES:-}" ]; then
  gather
  exit $failed
fi
if [ "${JUST:-}" = plain ]; then
  client plain 100 & runs+=($!)
  gather
elif [ -z "${JUST:-}" ]; then
  server & runs+=($!)
  client plain 45 & runs+=($!)
  gather
fi
# сцены — по три: каждой нужно 3 ГБ и четыре ядра
while [ $# -gt 0 ]; do
  for scene in "${@:1:3}"; do client "$scene" 200 "${scene%%[.@+]*}" & runs+=($!); done
  gather
  shift $(($# < 3 ? $# : 3))
done
exit $failed
