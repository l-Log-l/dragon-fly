#!/usr/bin/env bash
# Полный прогон мода, около 11 минут, на снимке: tools/all.sh [группа сцен…]; без групп — всё. FROM=.cache/was ENGINE=.cache/was — последний коммит.
# Две дорожки: сервер и юнит-тесты — в своей папке, сцены группами — в своей. Больше трёх сцен разом не пускать: каждой нужно 3 ГБ.
cd "$(dirname "$0")/.."
out=.cache/out
mkdir -p $out
[ $# -gt 0 ] && groups=("$@") || groups=("glue wave room" "show board hands" "part blow save late" "dock light water" "rain home rails" "crash fling" "grip carry net" "lag quake" "dust crumbs places" "kinds")
: > $out/all.txt
{
	if [ $# -eq 0 ]; then
		SHOT=shot2 bash tools/shot.sh bash tools/game.sh '' 40 > $out/all-server.txt 2>&1
		echo "сервер: код $?, $(grep -oE 'All [0-9]+ required tests passed|[0-9]+ required tests failed' $out/all-server.txt | tail -1)" >> $out/all.txt
	fi
	SHOT=shot2 bash tools/shot.sh bash tools/gradle.sh test > $out/all-unit.txt 2>&1
	echo "юнит-тесты: код $?" >> $out/all.txt
} &
for group in "${groups[@]}"; do
	bash tools/shot.sh bash tools/scenes.sh $group > "$out/all-${group%% *}.txt" 2>&1
	echo "$group: код $?" >> $out/all.txt
done
wait
grep -h ': код' $out/all.txt $(for group in "${groups[@]}"; do echo "$out/all-${group%% *}.txt"; done)
