#!/usr/bin/env bash
# Доказательства ядра на Rattle.
#
#   bash tools/rattle/prove.sh               доказать всё; приговор — код завершения
#   bash tools/rattle/prove.sh dev [НАЧАЛО]  быстрый круг: какие цели ещё открыты (только у функций с таким началом имени)
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- bash "/mnt$here/prove.sh" "$@"
fi
source "$(dirname "$0")/lay.sh"
lay dragonfly
cd "$toolchain"
if [ "${1:-}" = dev ]; then
  exec bazel run "${limits[@]}" //dragonfly/kernel:kernel.dev -- ${2:+--only "$2"}
fi
exec bazel build "${limits[@]}" //dragonfly/...
