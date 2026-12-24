#!/usr/bin/env bash
# Ловят ли контракты ошибки: портит ядро по одному месту, и каждый раз доказательство обязано отказать.
#
# Если испорченное доказывается, контракт этого места ничего не обещает.
set -euo pipefail
if ! grep -qi microsoft /proc/version 2>/dev/null; then
  here=$(cd "$(dirname "$0")" && pwd)
  MSYS_NO_PATHCONV=1 exec wsl.exe -d Ubuntu -- bash "/mnt$here/mutants.sh" "$@"
fi
source "$(dirname "$0")/lay.sh"
lay dragonfly-wrong
sources=$toolchain/dragonfly-wrong/kernel/src
cd "$toolchain"
failed=0

# wrong ФАЙЛ НАЧАЛО_ИМЕНИ БЫЛО СТАЛО ЧТО_ИСПОРЧЕНО
wrong() {
  local file=$sources/$1.rt answer code=0
  cp "$file" "$file.good"
  python3 -I - "$file" "$3" "$4" <<'END'
import sys
path, old, new = sys.argv[1:]
text = open(path, encoding='utf-8').read()
assert text.count(old) == 1, f'{old!r} встречается {text.count(old)} раз'
open(path, 'w', encoding='utf-8').write(text.replace(old, new))
END
  answer=$(bazel run "${limits[@]}" //dragonfly-wrong/kernel:kernel.dev -- --only "$1-$2" 2>&1) || code=$?
  mv "$file.good" "$file"
  if [ "$code" = 0 ]; then
    echo "ПРОПУЩЕНО: $5"
    failed=1
  elif ! grep -qE "doesn't prove|/proofs/" <<< "$answer"; then
    # отказ должен быть за доказательством, а не за опечаткой
    echo "СЛОМАНО НЕ ТО: $5"
    grep -m3 -A3 '^error' <<< "$answer" || tail -5 <<< "$answer"
    failed=1
  else
    echo "поймано: $5"
  fi
}

wrong fixed inside_world '&& p[2] < limit' '&& p[2] <= limit' 'граница мира на одну долю блока дальше'
wrong fixed round_div '(a - b / 2) / b' '(a + b / 2) / b' 'отрицательные делятся с округлением не к ближайшему'
wrong fixed isqrt '> 2 * root' '>= 2 * root' 'корень на единицу больше перед полным квадратом'
wrong rot impl-Quat-after '[a.w, a.x, a.y, -a.z]' '[a.w, a.x, a.y, a.z]' 'не тот знак в произведении поворотов'
wrong rot impl-Quat-matrix 'twice(x, y, -w, z, scale)' 'twice(x, y, w, z, scale)' 'не тот знак в матрице: она растягивает'
wrong rot impl-Quat-normalized 'w: share(v[3], length)' 'w: share(v[2], length)' 'перепутана часть кватерниона'
wrong rot impl-Frame-local 'sub(world, self.at)' 'sub(self.at, world)' 'точка тела с обратным знаком'
wrong sums product 'bc + db * c + dc * b' 'bc + db * b + dc * c' 'сдвиг моментов путает оси'
wrong sums impl-Sums-body '-spread(m, y, z, yz)' 'spread(m, y, z, yz)' 'не тот знак вне диагонали инерции'
wrong tally weigh 'corner(i));' 'corner(i ^ 1));' 'клетки взвешены на чужих местах'
wrong masks gather 'entries[row * 16 + x]' 'entries[row * 16 + 15 - x]' 'строка маски задом наперёд'
wrong packed put '& !mask |' '|' 'старая запись не стёрта'
wrong packed unpacked '{ i + per_word } else' '{ i + per_word - 1 } else' 'последняя запись слова пропущена'
wrong packed bits_for 'bits != 0' 'bits > 1' 'записи не хватает бита'
exit $failed
