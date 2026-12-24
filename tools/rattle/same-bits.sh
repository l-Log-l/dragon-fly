#!/usr/bin/env bash
# Одинаково ли отвечает ядро, собранное rustc и собранное Rattle: `crates/kernel/examples/same_bits.rs` обеими сборками.
#
# Доказан исходник, а в игру идёт машинный код от rustc. Здесь видно, что оба понимают этот исходник одинаково.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  source "$here/../env.sh"
  cd "$here/../.."
  # и с проверками переполнения: на разрешённых входах его не бывает
  checked=$(cargo run -q -p kernel --example same_bits)
  plain=$(cargo run -q --release -p kernel --example same_bits)
  proved=$(MSYS_NO_PATHCONV=1 wsl.exe -d Ubuntu -- bash "/mnt$here/same-bits.sh")
  echo "$proved"
  if [ "$checked" = "$proved" ] && [ "$plain" = "$proved" ]; then echo 'биты те же'; exit 0; fi
  printf 'rustc:\n%s\nrustc с проверками:\n%s\n' "$plain" "$checked"
  exit 1
fi
source "$(dirname "$0")/lay.sh"
lay dragonfly-same
program=$toolchain/dragonfly-same/same_bits
mkdir -p "$program/src"
cp "$project/crates/kernel/examples/same_bits.rs" "$program/src/main.rs"
cat > "$program/BUILD.bazel" <<'END'
load("//bazel:rules.bzl", "rattle_binary")

# Сама программа ничего не обещает: доказывать в ней нечего, важны только её ответы.
rattle_binary(
    name = "same_bits",
    proved = False,
    deps = [
        "//dragonfly-same/kernel",
        "//library/std",
    ],
)
END
cd "$toolchain"
bazel build "${limits[@]}" //dragonfly-same/same_bits >&2
bazel-bin/dragonfly-same/same_bits/same_bits
