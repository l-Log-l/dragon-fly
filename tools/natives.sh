#!/usr/bin/env bash
# Движок под Linux x86_64 для готового мода: tools/natives.sh. Библиотеки ложатся в mod/natives, откуда их берёт Gradle.
# Собирается в WSL, нужен rustup в нём. Годится для систем с glibc 2.35 и новее.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  # версия Rust — та же, что здесь: ею собран движок для Windows
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- bash "/mnt$here/natives.sh" "$(rustc --version | cut -d' ' -f2)"
fi
cd "$(dirname "$0")/.."
export PATH=$HOME/.cargo/bin:$PATH CARGO_TARGET_DIR=$HOME/dragonfly-target
rustup toolchain list | grep -q "^$1-" || rustup toolchain install "$1" --profile minimal
cargo "+$1" build --release --offline --locked --quiet -p bridge -p loader
mkdir -p mod/natives/linux-amd64
cp "$CARGO_TARGET_DIR"/release/libdragonfly_{engine,loader}.so mod/natives/linux-amd64/
ls -l mod/natives/linux-amd64
