#!/usr/bin/env bash
# Кусаются ли проверки: вносит ошибки по одной, старые и нарочные, и смотрит, кто упадёт. Около пяти минут.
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
sleep="-p world --test naps"
try "толчок не будит" crates/world/src/rest.rs '            if struck.is_empty() {' '            if time > 0.0 || struck.is_empty() {' "$sleep"
try "долги забыты" crates/world/src/rest.rs '            body.owes += time;' '            body.owes += 0.0 * time;' "$sleep"
try "весы спят по частям" crates/world/src/rest.rs 'const SMALL: usize = 64;' 'const SMALL: usize = 1;' "$sleep"
sieve="-p world --test sifting"
try "путь вдвое короче" crates/world/src/group.rs 'desk.paths[i][1] += run + swing * (body.reach + AROUND);' 'desk.paths[i][1] += (run + swing * (body.reach + AROUND)) * 0.5;' "$sieve"
try "граница забыта" crates/world/src/group.rs '&& !walled(BLOCK);' ';' "$sieve"
try "правка блоков не видна" crates/kernel/src/contact/sieve.rs 'let same = base.editions[0] == a.edition() && base.editions[2] == blocks.edition();' 'let same = true; if base.spare >= 0 { return true; }' "$sieve"
try "просвет шире настоящего" crates/world/src/group.rs 'free = one.apart(two) - AIR;' 'free = one.apart(two) - AIR + 0.25;' "$sieve"
passes="-p solver --test laws"
idle='touch.idle = if touch.cling == 0.0 && touch.low == 0.0 { touch.target[0] } else { f32::INFINITY };'
try "мимо липкой" crates/solver/src/sweep.rs "$idle" 'touch.idle = if touch.cling == 0.0 { touch.target[0] } else { f32::INFINITY };' "$passes"
try "мимо трения" crates/solver/src/sweep.rs "$idle" 'touch.idle = if touch.low == 0.0 { touch.target[0] } else { f32::INFINITY };' "$passes"
exit $missed
