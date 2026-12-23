#!/usr/bin/env bash
# Действует ли предел памяти: программа просит 400 МБ при потолке 200 МБ и должна быть остановлена.
set -u
systemd-run --user --scope --quiet -p MemoryMax=200M -p MemorySwapMax=0 -- \
  bash -c 'g=$(cut -d: -f3 /proc/self/cgroup); echo "группа $g"; echo "потолок $(cat /sys/fs/cgroup$g/memory.max)"; python3 -c "
b = bytearray(400 * 1024 * 1024)
for i in range(0, len(b), 4096): b[i] = 1
print(\"ПРЕДЕЛ НЕ ДЕЙСТВУЕТ\")"'
echo "код завершения $? (137 или 143 — предел сработал)"
systemd-run --user --scope --quiet -p MemoryMax=200M -- taskset -c 0-5 nice -n 19 bash -c 'echo "потоков внутри: $(nproc), приоритет $(nice)"'
echo "awk: $(readlink -f "$(command -v awk)")"
for t in find grep sed diff xargs tar; do printf '%s: ' "$t"; "$t" --version 2>&1 | head -1; done
