"""Диаграмма фризов по замеру `run.py frames`: сколько длился каждый кадр и каждый тик.

    python -X utf8 bench/chart.py ЗАМЕР ВЫХОД.png [--scenes pile:200,pile:1000] [--table pile:50,pile:200,…]

На каждом графике — средний из кругов: по самому долгому кадру слева, по времени сборки справа. В таблице — медианы, поэтому числа сходятся.
"""
import argparse
import bisect
import statistics

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.lines import Line2D

import run

SURFACE, INK, SOFT, GRID = "#191919", "#efefef", "#9c9c9c", "#333333"
COLOR = {"sable": "#e76624", "dragonfly": "#338ced"}
NAME = {"sable": "Sable 2.0.7, игра 1.21.1", "dragonfly": "Dragon Fly, игра 1.21.11"}
SHORT = {"sable": "Sable", "dragonfly": "Dragon Fly"}
FREEZE = 50
PIXELS = 700


def titled(name):
    kind, _, size = name.partition(":")
    return {"empty": "Пустая площадка", "pile": f"Куча: {size} ящиков", "mix": f"Железо с шерстью: {size}"}.get(kind, name)


def counted(number, one, few, many):
    """Число со словом в нужном падеже."""
    if number % 10 == 1 and number % 100 != 11:
        return f"{number} {one}"
    return f"{number} {few if number % 10 in (2, 3, 4) and number % 100 not in (12, 13, 14) else many}"


def series(ticks, shown):
    """Кадры и тики сцены: когда закончился, с, и сколько длился, мс. Ноль — начало сборки."""
    begin, end = ticks[0]["at_ns"] - ticks[0]["busy_ns"], ticks[-1]["at_ns"]
    here = shown[bisect.bisect_left(shown, begin):bisect.bisect_right(shown, end)]
    frames = [((after - begin) / 1e9, (after - before) / 1e6) for before, after in zip(here, here[1:])]
    return frames, [((tick["at_ns"] - begin) / 1e9, tick["busy_ns"] / 1e6) for tick in ticks]


def tallest(points, length):
    """Самый долгий на каждый столбик точек графика: ни один фриз не теряется, как бы узок он ни был."""
    out = [0.0] * PIXELS
    for at, took in points:
        # кадр занимает всё время, пока он висел на экране
        for i in range(max(int((at - took / 1e3) / length * PIXELS), 0), min(int(at / length * PIXELS), PIXELS - 1) + 1):
            out[i] = max(out[i], took)
    return [(i + 0.5) / PIXELS * length for i in range(PIXELS)], out


def strip(axes, side, points, length, high, words, last):
    x, y = tallest(points, length)
    axes.fill_between(x, y, color=COLOR[side], alpha=0.14, linewidth=0)
    axes.plot(x, y, color=COLOR[side], linewidth=1.6, solid_joinstyle="round")
    axes.axhline(FREEZE, color=SOFT, linewidth=1.1, dashes=(6, 4))
    axes.set(xlim=(0, length), ylim=(0, high))
    axes.tick_params(colors=SOFT, labelsize=13, length=0)
    axes.yaxis.set_major_locator(matplotlib.ticker.MaxNLocator(3, integer=True))
    axes.grid(axis="y", color=GRID, linewidth=1)
    axes.set_axisbelow(True)
    for edge in axes.spines.values():
        edge.set_visible(False)
    if last:
        axes.set_xlabel("секунд от начала сборки", color=SOFT, fontsize=13)
    else:
        axes.set_xticklabels([])
    worst = max(points, key=lambda point: point[1])
    right = worst[0] > length * 0.7
    axes.annotate(f"{worst[1]:.0f} мс", (min(max(worst[0], 0), length), worst[1]), xytext=(-10 if right else 10, -3), textcoords="offset points",
                  ha="right" if right else "left", va="top", color=INK, fontsize=15, fontweight="bold")
    over = [took for _, took in points if took > FREEZE]
    axes.text(0.995, 0.93, f"{SHORT[side]}: дольше 50 мс — {counted(len(over), *words)}", transform=axes.transAxes, ha="right", va="top", color=INK, fontsize=14,
              bbox={"facecolor": SURFACE, "edgecolor": "none", "pad": 3, "alpha": 0.85})


def main():
    ask = argparse.ArgumentParser()
    ask.add_argument("name")
    ask.add_argument("out")
    ask.add_argument("--scenes", default="pile:200,pile:1000")
    ask.add_argument("--table", default="empty,pile:50,pile:200,pile:400,pile:1000")
    ask.add_argument("--foot", default="")
    given = ask.parse_args()
    home = run.RUN / given.name
    rounds = {side: [run.read(at) | {"frames": run.frames(at)} for at in sorted(home.glob(f"{side}-*")) if (at / "frames.bin").exists()] for side in run.SIDES}
    told = {(side, scene): [run.smooth(one[scene], one["frames"]) for one in rounds[side] if scene in one]
            for side in run.SIDES for scene in dict.fromkeys(given.table.split(",") + given.scenes.split(","))}
    scenes = given.scenes.split(",")

    plt.rcParams["font.family"] = ["Segoe UI", "DejaVu Sans"]
    rows = given.table.split(",")
    tall = 2.9 + 4.6 * len(scenes) + 0.44 * (len(rows) + 2)
    figure = plt.figure(figsize=(16, tall), facecolor=SURFACE)
    figure.text(0.04, 1 - 0.55 / tall, "Где игра замирает: время каждого кадра и каждого тика", color=INK, fontsize=28, fontweight="bold", va="center")
    figure.text(0.04, 1 - 1.05 / tall, f"Ящики 3×3×3 разом собираются и падают в загон. 1920×1080, i5-14400F, RTX 5060, по 4 ГБ памяти, кругов: {len(rounds['sable'])}",
                color=SOFT, fontsize=16, va="center")
    figure.legend(handles=[Line2D([], [], color=COLOR[side], linewidth=5, label=NAME[side]) for side in run.SIDES]
                  + [Line2D([], [], color=SOFT, linewidth=1.3, dashes=(6, 4), label="50 мс: дольше — уже заметный фриз, а тик не успевает")],
                  loc="center left", bbox_to_anchor=(0.03, 1 - 1.55 / tall), ncols=3, frameon=False, labelcolor=INK, fontsize=15, handlelength=2)
    for number, scene in enumerate(scenes):
        top = 1 - (2.1 + 4.6 * number) / tall
        for column, (what, words, by) in enumerate((("кадры, мс на кадр", ("кадр", "кадра", "кадров"), "самый долгий кадр, мс"),
                                                    ("тики сервера, мс на тик", ("тик", "тика", "тиков"), "сборка, мс"))):
            chosen = {}
            for side in run.SIDES:
                order = sorted(range(len(told[side, scene])), key=lambda i: told[side, scene][i][by])
                one = [each for each in rounds[side] if scene in each][order[len(order) // 2]]
                chosen[side] = series(one[scene], one["frames"])
            left = 0.045 + column * 0.49
            figure.text(left, top - 0.18 / tall, f"{titled(scene)} — {what}", color=INK, fontsize=17, fontweight="bold", va="center")
            length = min(max(chosen[side][column][-1][0] for side in run.SIDES), 16)
            high = max(max(took for at, took in chosen[side][column] if at <= length) for side in run.SIDES) * 1.12
            high = max(high, FREEZE * 1.4)
            for row, side in enumerate(run.SIDES):
                axes = figure.add_axes((left, top - (1.95 + 1.75 * row) / tall, 0.455, 1.5 / tall), facecolor=SURFACE)
                strip(axes, side, [point for point in chosen[side][column] if point[0] <= length], length, high, words, row == 1)

    # таблица: у каждого числа своя колонка, слева Sable, справа мы
    heads = [("FPS", "FPS", "{:.0f}"), ("FPS, худший\n1 % кадров", "FPS 1 % худших", "{:.0f}"), ("Самый долгий\nкадр, мс", "самый долгий кадр, мс", "{:.0f}"),
             ("TPS", "TPS", "{:.1f}"), ("MSPT", "MSPT", "{:.1f}"), ("Сборка,\nмс", "сборка, мс", "{:.0f}"), ("Самый долгий тик\nпосле сборки, мс", "самый долгий тик, мс", "{:.0f}")]
    base = 0.44 * (len(rows) + 1) + 0.35
    figure.text(0.04, (base + 0.68) / tall, "Медианы по кругам: слева Sable, справа Dragon Fly", color=INK, fontsize=17, fontweight="bold", va="center")
    for column, (head, key, form) in enumerate(heads):
        x = 0.27 + column * 0.108
        figure.text(x, base / tall, head, color=SOFT, fontsize=14, ha="center", va="center")
        for row, scene in enumerate(rows):
            y = (base - 0.44 * (row + 1)) / tall
            if column == 0:
                figure.text(0.04, y, titled(scene), color=INK, fontsize=16, va="center")
            values = [statistics.median(one[key] for one in told[side, scene]) if told[side, scene] else None for side in run.SIDES]
            if key == "TPS":  # после долгого тика сервер догоняет, а полная скорость игры — двадцать
                values = [value and min(value, 20) for value in values]
            for side, value, shift, align in zip(run.SIDES, values, (-0.006, 0.006), ("right", "left")):
                figure.text(x + shift, y, "—" if value is None else form.format(value), color=INK if side == "dragonfly" else "#cfcfcf", fontsize=16, ha=align, va="center",
                            fontweight="bold" if side == "dragonfly" else "normal")
    if given.foot:
        figure.text(0.04, 0.2 / tall, given.foot, color=SOFT, fontsize=13, va="center")
    figure.savefig(given.out, dpi=100, facecolor=SURFACE)


if __name__ == "__main__":
    main()
