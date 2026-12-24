# Общее для скриптов этой папки: `source lay.sh`. Работает внутри WSL.
#
# Контракты лежат прямо в исходниках ядра, в строках `//@`: для rustc это примечания, для Rattle — код. Превращение
# одного в другое — снять `//@ ` и отрезать тесты; больше здесь не меняется ничего, поэтому доказано то же, что работает.

project=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
toolchain=$HOME/rattle-toolchain/src/rattle
export PATH=$HOME/bin:$HOME/.cargo/bin:$PATH
limits=(--noshow_progress --jobs="${JOBS:-8}" "--local_resources=memory=${MEMORY:-15000}")

# lay ПАПКА — раскладывает ядро в папку внутри самого Rattle: иначе Bazel заново доказал бы всю его библиотеку.
lay() {
  local to=$toolchain/$1/kernel source kind module
  rm -rf "$to.new"
  mkdir -p "$toolchain/$1"
  cp -r "$project/rattle/kernel" "$to.new"
  for module in $(sed -n 's/^\(pub \)\{0,1\}mod \([a-z_]*\);.*/\2/p' "$project/rattle/kernel/src/lib.rt"); do
    source=$project/crates/kernel/src/$module.rs
    # файл без контрактов остаётся обычным Rust: там переполнение — паника, а не долг доказать
    if grep -q '^ *//@' "$source"; then kind=rt; else kind=rs; fi
    sed -e '/^#\[cfg(test)\]/,$d' -e 's|^\( *\)//@ \{0,1\}|\1|' "$source" > "$to.new/src/$module.$kind"
  done
  rm -rf "$to"
  mv "$to.new" "$to"
}
