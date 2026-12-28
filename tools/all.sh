#!/usr/bin/env bash
# Полный прогон мода, около 11 минут, на снимке. FROM=.cache/was ENGINE=.cache/was — последний коммит.
#   tools/all.sh                       сервер, рецепты книги, юнит-тесты и все сцены
#   tools/all.sh dock light+sodium     юнит-тесты и эти сцены (см. tools/scenes.sh), и все с модом — tools/all.sh all+sodium
# Две дорожки: сервер и юнит-тесты — в своей папке, сцены — в своей.
cd "$(dirname "$0")/.."
out=.cache/out
mkdir -p $out
: > $out/all.txt
{
	for addon in '' :cookbook; do
		[ $# -eq 0 ] || break
		log=$out/all-server${addon:+-${addon#:}}.txt
		SHOT=shot2 bash tools/shot.sh bash tools/game.sh $addon '' 40 > "$log" 2>&1
		echo "сервер$addon: код $?, $(grep -oE 'All [0-9]+ required tests passed|[0-9]+ required tests failed' "$log" | tail -1)" >> $out/all.txt
	done
	SHOT=shot2 bash tools/shot.sh bash tools/gradle.sh test > $out/all-unit.txt 2>&1
	echo "юнит-тесты: код $?" >> $out/all.txt
} &
[ $# -gt 0 ] || set -- all
bash tools/shot.sh bash tools/scenes.sh "$@" > $out/all-scenes.txt 2>&1
wait
grep -h ': код' $out/all.txt $out/all-scenes.txt
