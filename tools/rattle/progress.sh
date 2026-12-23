#!/usr/bin/env bash
# Сколько осталось первой ступени сборки Rattle (она самая долгая).
set -euo pipefail
cd "$HOME/rattle-toolchain/src/rattle/build/stage1/bootstrap.work"
total=$(sed -n 's/^MIR: \([0-9]*\) batches$/\1/p' /mnt/d/dragonfly-engine/.cache/rattle-build.log | tail -1)
done=$(find . -maxdepth 1 -name 'Mir*' ! -name '*.*' | wc -l)
hour=$(find . -maxdepth 1 -name 'Mir*' ! -name '*.*' -mmin -60 | wc -l)
echo "пачек готово: $done из $total, за последний час: $hour"
