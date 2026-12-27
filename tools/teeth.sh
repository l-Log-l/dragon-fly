#!/usr/bin/env bash
# Кусаются ли проверки: возвращает старые ошибки по одной и смотрит, кто упадёт. Около двух минут.
# Портит не рабочую папку, а отдельную копию последнего коммита: .cache/was.
set -u
root="$(cd "$(dirname "$0")/.." && pwd)"
copy="$root/.cache/was"
[ -d "$copy" ] || git -C "$root" worktree add --detach "$copy" HEAD > /dev/null
git -C "$copy" checkout -q --detach "$(git -C "$root" rev-parse HEAD)" || exit 1
cd "$copy" || exit 1
source "$root/tools/env.sh"
export CARGO_TARGET_DIR="$root/.cache/was-target"
missed=0

try() { # имя, файл, старое, новое, какие проверки
  python -X utf8 - "$2" "$3" "$4" <<'P' || exit 1
import sys
path, old, new = sys.argv[1:]
text = open(path, encoding='utf-8', newline='').read()
assert text.count(old) == 1, (path, old, text.count(old))
open(path, 'w', encoding='utf-8', newline='').write(text.replace(old, new))
P
  bitten=$(timeout 100 cargo test --profile live -q $5 --no-fail-fast 2>&1 | grep -E "^    [a-z_:]+$|^error\[" | sort -u | head -3 | tr -s ' \n' ' ')
  git checkout -q -- "$2"
  touch "$2"
  [ -n "$bitten" ] || missed=$((missed + 1))
  echo "$1: ${bitten:-НИКТО НЕ ЗАМЕТИЛ}"
}

smashing="-p world --test smashing"
try "углы не открываются" crates/world/src/group.rs 'let fresh = body_a.wrecks > 0 || b.is_some_and(|b| self.members[b].body.wrecks > 0);' 'let fresh = false && (body_a.wrecks > 0 || b.is_some_and(|b| self.members[b].body.wrecks > 0));' "$smashing"
try "крошка не тормозит" crates/world/src/group.rs '        self.plow(ground, desk, time);' '        if time < 0.0 { self.plow(ground, desk, time); }' "$smashing"
try "вес по корню" crates/world/src/smash.rs '.map(|i| self.members[i].body.mass()))' '.map(|i| 1.0 / self.members[i].body.mass().sqrt()))' "$smashing"
try "щель трясёт" crates/kernel/src/contact.rs '    squeeze(out);' '    if out.is_empty() { squeeze(out); }' "-p kernel --lib contact"
exit $missed
