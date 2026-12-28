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
# собранное аддонами у каждого своё: его не копируют и не убирают
copy() {
	MSYS_NO_PATHCONV=1 robocopy "$windows\\${1//\//\\}" "$windows\\.cache\\$name\\${2//\//\\}" /MIR /XD build .gradle /NFL /NDL /NJH /NJS /NP > /dev/null
	[ $? -lt 8 ] || { echo "снимок не удался: $1"; exit 1; }
}
# cargo судит о переменах по меткам времени: файл из другого дерева или поправленный, пока снимок ещё собирался, показался бы ему прежним.
# Поэтому движок сличаем по содержимому, а метка у сменившегося — нынешняя
python -I - "$root/$engine/crates" "$snap/crates" << 'PY' || { echo "снимок не удался: crates"; exit 1; }
import filecmp, os, shutil, sys
source, goal = sys.argv[1:]
files = lambda top: {os.path.relpath(os.path.join(folder, name), top) for folder, _, names in os.walk(top) for name in names}
for file in files(goal) - files(source):
    os.remove(os.path.join(goal, file))
for file in files(source):
    ours, theirs = os.path.join(source, file), os.path.join(goal, file)
    if not os.path.exists(theirs) or not filecmp.cmp(ours, theirs, shallow=False):
        os.makedirs(os.path.dirname(theirs), exist_ok=True)
        shutil.copyfile(ours, theirs)
PY
for part in mod/src mod/gradle tools .cargo; do copy "$from/$part" "$part"; done
for part in addons ${LOCAL:+local}; do [ -d "$root/$part" ] && copy "$part" "$part"; done
cp -u "$root/$engine"/{Cargo.toml,Cargo.lock} "$root/LICENSE" "$snap/"
cp -u "$root/$from"/mod/{build.gradle,settings.gradle,gradle.properties,gradlew,gradlew.bat} "$snap/mod/"
cd "$snap" && exec bash "$root/tools/fast.sh" "$@"
