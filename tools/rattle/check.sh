#!/usr/bin/env bash
# Проверка окружения WSL для сборки Rattle: только читает, ничего не ставит.
set -u
printf 'система: %s | ядро %s | пользователь %s\n' "$(. /etc/os-release; echo "$PRETTY_NAME")" "$(uname -r)" "$(id -un)"
printf 'потоков %s | ОЗУ %s | своп %s | свободно в $HOME %s\n' "$(nproc)" "$(free -g | awk '/^Mem/{print $2" ГБ"}')" \
  "$(free -g | awk '/^Swap/{print $2" ГБ"}')" "$(df -h --output=avail "$HOME" | tail -1 | tr -d ' ')"
grep -qw avx2 /proc/cpuinfo && echo 'AVX2: есть' || echo 'AVX2: НЕТ'
for tool in git curl gcc g++ make python3 rustup cargo rustc bazel bazelisk node npm unzip xz zstd patch file; do
  path=$(command -v "$tool" 2>/dev/null || true)
  if [ -z "$path" ]; then echo "  $tool: нет"; continue; fi
  case "$path" in /mnt/*) echo "  $tool: $path (это программа Windows, не годится)"; continue;; esac
  ver=$("$tool" --version </dev/null 2>/dev/null | head -1)
  echo "  $tool: $path  $ver"
done
echo "bash $BASH_VERSION | $(ls --version | head -1)"
ls -d "$HOME"/.cargo "$HOME"/.rustup "$HOME"/rattle "$HOME"/.cache/bazel* 2>/dev/null || echo 'в $HOME нет .cargo, .rustup, rattle, кэша bazel'
