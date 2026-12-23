#!/usr/bin/env bash
# Доказательства ядра на Rattle.
#
#   bash tools/rattle/prove.sh               доказать всё; приговор — код завершения
#   bash tools/rattle/prove.sh dev [НАЧАЛО]  быстрый круг: какие цели ещё открыты (только у функций с таким началом имени)
#
# Контракты лежат прямо в исходниках ядра, в строках `//@`: для rustc это примечания, для Rattle — код. Превращение
# одного в другое — снять `//@ ` и отрезать тесты; больше здесь не меняется ничего, поэтому доказано то же, что работает.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- bash "/mnt$here/prove.sh" "$@"
fi

project=$(cd "$(dirname "$0")/../.." && pwd)
toolchain=$HOME/rattle-toolchain/src/rattle
# Папка внутри самого Rattle: иначе Bazel заново доказал бы всю его библиотеку.
package=$toolchain/dragonfly
export PATH=$HOME/bin:$PATH

mkdir -p "$package"
for crate in "$project"/rattle/*/; do
  name=$(basename "$crate")
  rm -rf "$package/$name.new"
  cp -r "$crate" "$package/$name.new"
  for module in $(sed -n 's/^\(pub \)\{0,1\}mod \([a-z_]*\);.*/\2/p' "$crate/src/lib.rt"); do
    source=$project/crates/$name/src/$module.rs
    [ -e "$source" ] || continue
    # файл без контрактов остаётся обычным Rust: там переполнение — паника, а не долг доказать
    if grep -q '^ *//@' "$source"; then kind=rt; else kind=rs; fi
    sed -e '/^#\[cfg(test)\]/,$d' -e 's|^\( *\)//@ \{0,1\}|\1|' "$source" > "$package/$name.new/src/$module.$kind"
  done
  rm -rf "$package/$name"
  mv "$package/$name.new" "$package/$name"
done

cd "$toolchain"
limits=(--jobs="${JOBS:-8}" "--local_resources=memory=${MEMORY:-15000}")
if [ "${1:-}" = dev ]; then
  crate=${CRATE:-kernel}
  exec bazel run --noshow_progress "${limits[@]}" "//dragonfly/$crate:$crate.dev" -- ${2:+--only "$2"}
fi
exec bazel build --noshow_progress "${limits[@]}" //dragonfly/...
