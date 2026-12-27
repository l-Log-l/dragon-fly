#!/usr/bin/env bash
# Команда на снимке проекта: рабочее дерево тем временем можно править. tools/shot.sh КОМАНДА…
# Пока снимок копируется (секунду-две), crates, mod, tools и addons не трогать.
#   SHOT=shot2          в другой папке .cache/shot2: так независимые проверки идут одновременно
#   ENGINE=.cache/was   движок не нынешний, а из этого рабочего дерева git: если в crates незаконченная работа
#   FROM=.cache/was     и мод оттуда же: проверка последнего коммита
#   LOCAL=1             вместе с папкой local
# Снимок делит с проектом кэши через junction .cache/{cargo,gradle,packs}: убирая папку, сначала снять их `cmd /c rmdir`.
set -e
root=$(cd "$(dirname "$0")/.." && pwd); name=${SHOT:-shot}; snap=$root/.cache/$name; engine=${ENGINE:-.}; from=${FROM:-.}
windows=$(cygpath -w "$root")
mkdir -p "$snap/.cache/out" "$root/.cache/packs"
for shared in cargo gradle packs; do
	[ -e "$snap/.cache/$shared" ] || MSYS_NO_PATHCONV=1 cmd /c mklink /J "$windows\\.cache\\$name\\.cache\\$shared" "$windows\\.cache\\$shared" > /dev/null
done
set +e
copy() {
	MSYS_NO_PATHCONV=1 robocopy "$windows\\${1//\//\\}" "$windows\\.cache\\$name\\${2//\//\\}" /MIR /NFL /NDL /NJH /NJS /NP > /dev/null
	[ $? -lt 8 ] || { echo "снимок не удался: $1"; exit 1; }
}
copy "$engine/crates" crates
for part in mod/src mod/gradle tools .cargo; do copy "$from/$part" "$part"; done
for part in addons ${LOCAL:+local}; do [ -d "$root/$part" ] && copy "$part" "$part"; done
cp -u "$root/$engine"/{Cargo.toml,Cargo.lock} "$root/LICENSE" "$snap/"
# у другого движка файлы другие, а метки времени старые: сборка этого не заметила бы
if [ "$(cat "$snap/.cache/engine" 2> /dev/null)" != "$engine" ]; then
	rm -rf "$snap"/target/*/.fingerprint; echo "$engine" > "$snap/.cache/engine"
fi
cp -u "$root/$from"/mod/{build.gradle,settings.gradle,gradle.properties,gradlew,gradlew.bat} "$snap/mod/"
cd "$snap" && exec bash "$root/tools/fast.sh" "$@"
