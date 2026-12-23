#!/usr/bin/env bash
# Сборка Rattle из исходников внутри WSL.
#
#   bash build.sh            начать или продолжить с последней готовой ступени
#   MEMORY=6G CORES=0-5 JOBS=1 bash build.sh    пределы: память, потоки, число заданий первой ступени (каждое до 4 ГиБ)
#
# Шаги те же, что в rattle/bootstrap.sh, и берутся из rattle/bootstrap/steps.sh. Отличие одно: исходный скрипт при
# каждом запуске стирает все ступени, а этот продолжает. Всё лежит в ~/rattle-toolchain, система не меняется.
set -euo pipefail
shopt -s inherit_errexit

commit=3237c1496bb7566637d2bacf51c67d8c984d4e56
# Одинаков у независимых сборок этого коммита: сборка воспроизводима бит в бит.
expected=f33002fbf311d44a0c1d4df229dbcbed5bdb06e401a992fb12f615fdc35747e0
origin=${RATTLE_ORIGIN:-https://github.com/anthropics/rattle}
base=$HOME/rattle-toolchain

if [ "${1:-}" != inside ]; then
  exec systemd-run --user --scope --quiet --collect --unit=rattle-build \
    -p MemoryMax="${MEMORY:-6G}" -p MemorySwapMax="${SWAP:-8G}" -- \
    env JOBS="${JOBS:-1}" taskset -c "${CORES:-0-5}" nice -n 19 bash "$(realpath "$0")" inside
fi

mkdir -p "$base"/{gnubin,logs}
# Rattle просит GNU coreutils, а в Ubuntu 26.04 под обычными именами стоят uutils. GNU лежат рядом как gnu*.
for tool in /usr/bin/gnu*; do ln -sfn "$tool" "$base/gnubin/${tool#/usr/bin/gnu}"; done
export PATH=$base/gnubin:$HOME/.cargo/bin:/usr/local/bin:/usr/bin:/bin
ls --version | grep -q 'GNU coreutils' || { echo 'нет GNU coreutils' >&2; exit 1; }

if [ ! -d "$base/src/.git" ]; then
  rm -rf "$base/src.new"
  git clone --quiet --no-checkout "$origin" "$base/src.new"
  git -C "$base/src.new" -c advice.detachedHead=false checkout --quiet "$commit"
  mv "$base/src.new" "$base/src"
fi
[ "$(git -C "$base/src" rev-parse HEAD)" = "$commit" ] || { echo "исходники не на коммите $commit" >&2; exit 1; }
[ -z "$(git -C "$base/src" status --porcelain --untracked-files=no)" ] || { echo 'исходники изменены' >&2; exit 1; }

cd "$base/src/rattle"
(cd ../antt && rustup target add x86_64-unknown-linux-musl)
source bootstrap/steps.sh
export ANTT_CACHE_DIR=$PWD/build/stage1/antt-cache
ready=$PWD/build/ready
mkdir -p "$ready" build/stage1

stage() {
  if [ -e "$ready/$1" ]; then echo "== $1: готово раньше"; return; fi
  local begin=$SECONDS
  echo "== $1: начало $(date '+%d.%m %H:%M:%S'), потоков $(nproc), заданий $JOBS"
  "$1"
  touch "$ready/$1"
  echo "== $1: готово за $(((SECONDS - begin) / 60)) мин"
}

stage0() { build_antt; generate_sources; bootstrap/mounts/generate.sh; }
# Эту ступень stage0.sh сам продолжает с места остановки, поэтому её папка не стирается.
stage1() { compile_with_antt build/stage1/bootstrap; }
fresh() { rm -rf "$1"; mkdir -p "$1"; }
stage2() {
  fresh build/stage2
  compile_with_prover build/stage1/bootstrap build/stage2
  build_image
  link build/stage1/bootstrap build/stage2 rattle --image "$image"
}
stage3() {
  fresh build/stage3
  optimize build/stage2/rattle build/stage3
  link build/stage2/rattle build/stage3 rattle --image "$image"
}
optimized() {
  fresh "build/stage$1"
  optimize "build/stage$(($1 - 1))/rattle" "build/stage$1" -O3 --profile compiler/cli/rattle/profile.txt
  link "build/stage$(($1 - 1))/rattle" "build/stage$1" rattle --image "$image"
}
stage4() { optimized 4; }
stage5() { optimized 5; }
finish() { diff --recursive --brief build/stage4 build/stage5; install build/stage5/rattle build/rattle; }

for part in stage0 stage1 stage2 stage3 stage4 stage5 finish; do stage "$part"; done

actual=$(sha256sum build/rattle | cut -d ' ' -f 1)
echo "SHA-256 $actual"
[ "$actual" = "$expected" ] || { echo "НЕ СОВПАЛ с независимыми сборками: $expected" >&2; exit 1; }
echo "Совпал с независимыми сборками. Компилятор: $PWD/build/rattle"
