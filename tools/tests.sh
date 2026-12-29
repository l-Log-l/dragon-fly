#!/usr/bin/env bash
# Все проверки движка, около 25 с: собрать и пустить группами разом. На экран — итог и начало каждой неудачи, целиком — в .cache/out/t-*.log.
# Одна: source tools/env.sh; cargo test --profile live -q -p world --test beings ИМЯ -- --nocapture
cd "$(dirname "$0")/.." && source tools/env.sh
mkdir -p .cache/out
one() {
	local name=$1 log=.cache/out/t-$1.log code=0
	shift
	timeout 118 cargo test --no-fail-fast --profile live "$@" > "$log" 2>&1 || code=$?
	echo "== $name: код $code; $(grep -E '^test result' "$log" | awk '{p+=$4; f+=$6} END {print "прошло " p ", упало " f}')"
	grep -E "^(error|warning: unused)|^test .*FAILED|panicked at" -A2 "$log" | cut -c1-300 | head -"${LINES_MOST:-10}"
	return $code
}
if ! cargo test --profile live -p world -p solver -p bridge -p loader -p kernel --no-run > .cache/out/t-build.log 2>&1; then
	grep -E "^error" -A8 .cache/out/t-build.log | head -40
	exit 1
fi
runs=() failed=0
one kernel -p kernel & runs+=($!)
one bridge -p bridge & runs+=($!)
one small -p world --lib --test motion --test border --test joints --test extremes --test parting --test sticky --test smashing --test cords --test beings --test devices --test helm --test belts & runs+=($!)
one saving -p world --test saving --test piles & runs+=($!)
one water -p world --test water & runs+=($!)
one walk -p world --test walking & runs+=($!)
one naps -p world --test naps & runs+=($!)
one quarrels -p world --test quarrels & runs+=($!)
one loader -p loader -p solver & runs+=($!)
for run in "${runs[@]}"; do
	wait "$run" || failed=$((failed + 1))
done
exit $failed
