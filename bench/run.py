"""Замер Dragon Fly и Sable на одних и тех же сценах.

    python -X utf8 bench/run.py numbers [--rounds 3] [--scenes warm,empty,pile:100,…]    сервер без окна: сколько стоит
    python -X utf8 bench/run.py frames [--rounds 3] [--scenes empty,pile:200,…]          игра с невидимым окном: FPS и фризы, 1920×1080
    python -X utf8 bench/run.py film --scenes pile:200 [--only sable]                    то же, но с роликом
    python -X utf8 bench/run.py table                                                    итоги последнего замера

Моды берутся готовыми файлами: Sable — оригинальный, с Modrinth, Dragon Fly — собранный `tools/gradle.sh remapJar`. Настройки у обоих свои,
какие есть сразу после установки; у Dragon Fly выключено только разрушение блоков от удара: Sable его не считает.
Круги идут вперемешку, итог — медиана.
"""
import argparse
import csv
import json
import os
import pathlib
import shutil
import statistics
import struct
import subprocess
import sys
import time

HOME = pathlib.Path(__file__).resolve().parent
ROOT = HOME.parent
RUN = HOME / "run"
SIDES = ("sable", "dragonfly")
SCENES = "warm,empty,pile:50,pile:100,pile:200,pile:400,mix:200,cube:31,tower:10,tower:20,press,shot"

SERVER = """level-type=minecraft\\:flat
generate-structures=false
online-mode=false
spawn-protection=0
view-distance=8
simulation-distance=8
difficulty=peaceful
gamemode=spectator
server-port={port}
sync-chunk-writes=false
max-tick-time=-1
pause-when-empty-seconds=-1
level-name=world
"""

OPTIONS = """renderDistance:8
simulationDistance:8
maxFps:{fps}
enableVsync:false
fov:-0.5
guiScale:1
soundCategory_master:0.0
pauseOnLostFocus:false
tutorialStep:none
onboardAccessibility:false
skipMultiplayerWarning:true
joinedFirstServer:true
inactivityFpsLimit:"minimized"
renderClouds:"false"
narrator:0
"""


def gradle(*tasks, log):
    env = {**os.environ, "GRADLE_USER_HOME": str(ROOT / ".cache/gradle"), "TEMP": str(ROOT / ".cache/tmp"), "TMP": str(ROOT / ".cache/tmp")}
    with open(log, "w", encoding="utf-8") as to:
        return subprocess.run([str(HOME / "gradlew.bat"), "--console=plain", *tasks], cwd=HOME, env=env, stdout=to, stderr=subprocess.STDOUT).returncode


def fast(at):
    """Держит игру на быстрых ядрах: иначе Windows то и дело переносит потоки на медленные, и замер гуляет. Обоим одинаково."""
    find = f"Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object {{ $_.CommandLine -like '*bench.out={at.as_posix()}*' }} | ForEach-Object {{ $p = Get-Process -Id $_.ProcessId; $p.ProcessorAffinity = 0xFFF; $p.PriorityClass = 'AboveNormal'; $_.ProcessId }}"
    for _ in range(40):
        if subprocess.run(["powershell", "-NoProfile", "-Command", find], capture_output=True, text=True).stdout.strip():
            return
        time.sleep(0.5)


def play(side, kind, scenes, at, extra=(), fps=120):
    """Один запуск игры. 260 кадров в секунду для неё — без предела."""
    at.mkdir(parents=True, exist_ok=True)
    place = RUN / f"{side}-{kind}"
    if kind == "server":
        shutil.rmtree(place / "world", ignore_errors=True)
        place.mkdir(parents=True, exist_ok=True)
        (place / "eula.txt").write_text("eula=true\n")
        (place / "server.properties").write_text(SERVER.format(port=25601 + SIDES.index(side)))
    else:
        world = RUN / f"{side}-server" / "world"
        if not world.exists():
            sys.exit(f"сначала нужен замер на сервере: он создаёт мир ({world})")
        shutil.rmtree(place / "saves", ignore_errors=True)
        shutil.copytree(world, place / "saves" / "bench")
        (place / "options.txt").write_text(OPTIONS.format(fps=fps))
    start = time.time()
    running = subprocess.Popen([sys.executable, "-X", "utf8", "-c", f"import sys; sys.path.insert(0, r'{HOME}'); import run, pathlib; run.fast(pathlib.Path(r'{at}'))"])
    code = gradle(f":{side}:{kind}", f"-Pscenes={scenes}", f"-Pout={at.as_posix()}", *extra, log=at / "log.txt")
    running.wait()
    done = (at / "ticks.csv").exists()
    print(f"{side} {kind}: код {code}, {'готово' if done else 'НЕ ДОШЁЛ ДО КОНЦА, ' + str(at / 'log.txt')}, {time.time() - start:.0f} с", flush=True)
    return done


def read(at):
    """Сцены одного запуска: тики и, если нужны, все тела."""
    stages = {}
    with open(at / "ticks.csv", encoding="utf-8") as file:
        for row in csv.DictReader(file):
            stages.setdefault(row["stage"], []).append({key: int(value) for key, value in row.items() if key != "stage"})
    data = (at / "states.bin").read_bytes()
    here = 0
    for ticks in stages.values():
        for tick in ticks:
            _, count = struct.unpack_from(">ii", data, here)
            here += 8
            tick["all"] = [struct.unpack_from(">i6f", data, here + 28 * i) for i in range(count)]
            here += 28 * count
    return stages


GROUND = -60


def sums(name, ticks):
    """Чего стоила сцена и правильно ли она прошла."""
    after = ticks[1:]
    ms = sorted(tick["busy_ns"] / 1e6 for tick in after)
    wall = (after[-1]["at_ns"] - after[0]["at_ns"]) / 1e9
    calm = ticks[-60:]
    last = ticks[-1]["all"]
    bottom = min((one[5] for one in last), default=GROUND)
    out = {
        "сборка, мс": ticks[0]["busy_ns"] / 1e6,
        "тик, мс": statistics.fmean(ms),
        "тик p95": ms[int(len(ms) * 0.95)],
        "худший тик": ms[-1],
        "покой, мс": statistics.fmean(tick["busy_ns"] / 1e6 for tick in calm),
        "процессор, мс/тик": sum(tick["process_ns"] for tick in after) / 1e6 / len(after),
        "в стороне, мс": statistics.fmean(tick["aside_us"] / 1e3 for tick in after),
        "тиков/с": (len(after) - 1) / wall,
        "замедлено": sum(tick["slowed"] > 0 for tick in after),
        "тел": len(last),
        "в полу, блоков": max(0.0, GROUND - bottom),
        "скорость в конце": statistics.fmean([one[4] for one in last]) if last else 0.0,
    }
    if name.startswith("tower"):
        # верх должен остаться там, где был
        first = max(one[6] for one in ticks[0]["all"])
        out["осела, блоков"] = first - max(one[6] for one in last)
        out["уехала вбок"] = max((one[1] ** 2 + one[3] ** 2) ** 0.5 for one in [(o[0], o[1] - 0.5, o[2], o[3] - 0.5) for o in last])
    if name == "press":
        out["плита осела"] = GROUND + 1 - max(last, key=lambda one: one[6] - one[5])[5]
    if name == "shot":
        far = {}
        for tick in ticks:
            for one in tick["all"]:
                far[one[0]] = max(far.get(one[0], -99), one[1])
        lanes = {one[0]: round((one[3] + 30) / 20) for one in ticks[0]["all"]}
        out["пробили стену"] = " ".join(f"{50 * 2 ** lanes[key]}:{'да' if x > 21.5 else 'нет'}" for key, x in sorted(far.items(), key=lambda pair: lanes.get(pair[0], 9)) if key in lanes)
    return out


def frames(at):
    """Когда был готов каждый кадр; None — этот запуск их не записывал."""
    file = at / "frames.bin"
    return struct.unpack(f">{file.stat().st_size // 8}q", file.read_bytes()) if file.exists() else None


def smooth(ticks, shown):
    """Каким это видел игрок: от начала сборки до конца сцены."""
    begin, end = ticks[0]["at_ns"] - ticks[0]["busy_ns"], ticks[-1]["at_ns"]
    here = [at for at in shown if begin <= at <= end]
    took = sorted((after - before) / 1e6 for before, after in zip(here, here[1:]))
    worst = took[-max(len(took) // 100, 1):]
    busy = sorted(tick["busy_ns"] / 1e6 for tick in ticks[1:])
    # отстал ли сервер от часов: у игры на это двадцать тиков в секунду
    return {
        "FPS": len(took) / (sum(took) / 1e3),
        "FPS 1 % худших": 1e3 / statistics.fmean(worst),
        "самый долгий кадр, мс": took[-1],
        "кадров дольше 50 мс": sum(one > 50 for one in took),
        "простояло, мс": sum(one for one in took if one > 50),
        "TPS": (len(ticks) - 1) / ((ticks[-1]["at_ns"] - ticks[0]["at_ns"]) / 1e9),
        "MSPT": statistics.fmean(busy),
        "MSPT p95": busy[int(len(busy) * 0.95)],
        "самый долгий тик, мс": busy[-1],
        "сборка, мс": ticks[0]["busy_ns"] / 1e6,
        "замедлено": sum(tick["slowed"] > 0 for tick in ticks[1:]),
    }


def table(rounds):
    """Медианы по кругам."""
    told = {}
    for side in SIDES:
        for at in rounds.get(side, []):
            shown = frames(at)
            for name, ticks in read(at).items():
                told.setdefault(name, {}).setdefault(side, []).append(smooth(ticks, shown) if shown else sums(name, ticks))
    out = {}
    for name, sides in told.items():
        print(f"\n== {name}")
        keys = list(next(iter(sides.values()))[0])
        for key in keys:
            line = {}
            for side in SIDES:
                values = [one[key] for one in sides.get(side, [])]
                if not values:
                    continue
                line[side] = values[0] if isinstance(values[0], str) else statistics.median(values)
            out.setdefault(name, {})[key] = line
            show = "   ".join(f"{side} {value if isinstance(value, str) else format(value, '9.3f')}" + ("" if isinstance(value, str) or len(sides[side]) < 2 else
                    f" ({min(one[key] for one in sides[side]):.2f}…{max(one[key] for one in sides[side]):.2f})") for side, value in line.items())
            print(f"  {key:20} {show}")
    return out


def main():
    ask = argparse.ArgumentParser()
    ask.add_argument("what", choices=["numbers", "frames", "film", "table"])
    ask.add_argument("--rounds", type=int, default=1)
    ask.add_argument("--first", type=int, default=0, help="с какого круга продолжить")
    ask.add_argument("--scenes", default=SCENES)
    ask.add_argument("--only", choices=SIDES)
    ask.add_argument("--name", default="last")
    # всё незнакомое уходит в Gradle: -Pwidth=1080
    given, given_extra = ask.parse_known_args()
    given.extra = given_extra
    home = RUN / given.name
    sides = [given.only] if given.only else list(SIDES)
    if given.what in ("numbers", "frames"):
        kind, more, fps = ("server", [], 0) if given.what == "numbers" else ("client", ["-Pframes=true", "-Pwidth=1920", "-Pheight=1080"], 260)
        for number in range(given.first, given.first + given.rounds):
            # вперемешку: если машина нагреется или займётся другим, достанется обоим
            for side in sides if number % 2 == 0 else sides[::-1]:
                shutil.rmtree(home / f"{side}-{number}", ignore_errors=True)
                play(side, kind, given.scenes, home / f"{side}-{number}", [*more, *given.extra], fps)
    if given.what == "film":
        ffmpeg = shutil.which("ffmpeg") or "C:/ffmpeg/bin/ffmpeg.exe"
        for side in sides:
            shutil.rmtree(home / f"{side}-film", ignore_errors=True)
            play(side, "client", given.scenes, home / f"{side}-film", [f"-Pfilm={ffmpeg}", *given.extra])
        return
    rounds = {side: [at for at in sorted(home.glob(f"{side}-*")) if (at / "ticks.csv").exists() and not at.name.endswith("film")] for side in SIDES}
    told = table(rounds)
    (home / "table.json").write_text(json.dumps(told, ensure_ascii=False, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
