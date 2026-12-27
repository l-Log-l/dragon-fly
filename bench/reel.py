"""Собирает из съёмки вертикальный ролик: сверху Sable, снизу Dragon Fly, на обоих — живой замер этого же прогона.

    python -X utf8 bench/reel.py СЦЕНА ВЫХОД.mp4 --title "400 ящиков" [--name last] [--before 1.0] [--until 14] [--slow 1] [--card "строка|строка"]

Оба прогона сведены по тику сборки. Время настоящее: замерла игра — замер и её кадр. С --slow всё замедлено одинаково, и это написано на экране.
Сцену, которую сама игра шла медленнее (`Stage.rate`), подписать через --note.
"""
import argparse
import csv
import pathlib
import shutil
import statistics
import subprocess

import numpy as np
from PIL import Image, ImageDraw, ImageFont

HOME = pathlib.Path(__file__).resolve().parent
FFMPEG = shutil.which("ffmpeg") or "C:/ffmpeg/bin/ffmpeg.exe"
WIDTH, HEIGHT, RATE = 1080, 1920, 60
SIDES = ("sable", "dragonfly")
NAMES = {"sable": ("Sable 2.0.7", "Minecraft 1.21.1"), "dragonfly": ("Dragon Fly", "Minecraft 1.21.11")}
# верх и низ закрывают кнопки YouTube: там только фон и мелкие условия
TOP, GAP = 236, 14
GRAPH = 120
LIMIT = 50.0
INK, PALE, BACK = (245, 247, 250), (150, 160, 175), (14, 17, 23)
TINTS = {"sable": (255, 170, 70), "dragonfly": (90, 210, 255)}
GOOD, BAD = (110, 230, 140), (255, 95, 85)


def font(size, style="Bold"):
    one = ImageFont.truetype("C:/Windows/Fonts/bahnschrift.ttf", size)
    one.set_variation_by_name(style)
    return one


class Side:
    """Один прогон: кадры, тики и где между ними общий ноль."""

    def __init__(self, name, at, stage, before):
        self.name = name
        file = at / (stage.replace(":", "-") + ".mp4")
        start = int((at / (file.name + ".start")).read_text())
        with open(at / "ticks.csv", encoding="utf-8") as rows:
            self.ticks = [row for row in csv.DictReader(rows) if row["stage"] == stage]
        zero = int(self.ticks[0]["at_ns"]) - int(self.ticks[0]["busy_ns"])
        # тик на графике стоит там, где закончился
        self.times = np.array([(int(row["at_ns"]) - zero) / 1e9 for row in self.ticks])
        self.busy = np.array([int(row["busy_ns"]) / 1e6 for row in self.ticks])
        self.offset = (zero - start) / 1e9 - before
        probe = subprocess.run([FFMPEG.replace("ffmpeg.exe", "ffprobe.exe"), "-v", "error", "-select_streams", "v", "-show_entries", "stream=width,height", "-of", "csv=p=0", str(file)],
                               capture_output=True, text=True).stdout.strip().split(",")
        self.width, self.height = int(probe[0]), int(probe[1])
        self.pipe = subprocess.Popen([FFMPEG, "-v", "error", "-ss", f"{max(0, self.offset):.4f}", "-i", str(file), "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], stdout=subprocess.PIPE)
        self.number, self.frame = -1, np.zeros((self.height, self.width, 3), np.uint8)

    def at(self, number):
        """Кадр с таким номером; после последнего остаётся последний."""
        size = self.width * self.height * 3
        while self.number < number:
            data = self.pipe.stdout.read(size)
            self.number += 1
            if len(data) < size:
                self.number = 1 << 40
                break
            self.frame = np.frombuffer(data, np.uint8).reshape(self.height, self.width, 3)
        return self.frame

    def tick(self, time):
        """Средний тик за последние полсекунды и сколько тиков в секунду выходит."""
        near = (self.times <= time) & (self.times > time - 0.5)
        if time < 0:
            return None
        # игра висит внутри долгого тика: он уже идёт, и сервер стоит
        done = int(np.searchsorted(self.times, time, side="right"))
        running = (time - (self.times[done - 1] if done else 0.0)) * 1000 if done < len(self.times) else 0
        mean = float(self.busy[near].mean()) if near.any() else 0.0
        return max(mean, running if running > 100 else 0.0)


def text(draw, at, line, size, color, style="Bold", anchor="la", shade=True):
    face = font(size, style)
    if shade:
        draw.text((at[0] + 2, at[1] + 3), line, font=face, fill=(0, 0, 0), anchor=anchor)
    draw.text(at, line, font=face, fill=color, anchor=anchor)


def main():
    ask = argparse.ArgumentParser()
    ask.add_argument("stage")
    ask.add_argument("out")
    ask.add_argument("--title", required=True)
    ask.add_argument("--under", default="")
    ask.add_argument("--name", default="last")
    ask.add_argument("--before", type=float, default=1.0)
    ask.add_argument("--until", type=float, default=14)
    ask.add_argument("--slow", type=float, default=1)
    ask.add_argument("--note", default="", help="надпись в углу, например «замедлено ×5»")
    ask.add_argument("--card", default="")
    ask.add_argument("--foot", default="")
    ask.add_argument("--scale", type=float, default=0, help="верх графика, мс; 0 — по худшему тику")
    ask.add_argument("--plain", action="store_true", help="без счётчиков: сцена про правильность, а не про цену")
    given = ask.parse_args()
    home = HOME / "run" / given.name
    sides = [Side(name, home / f"{name}-film", given.stage, given.before) for name in SIDES]
    tall = sides[0].height
    scale = given.scale or max(110.0, *(float(one.busy.max()) * 1.05 for one in sides))

    still = Image.new("RGB", (WIDTH, HEIGHT), BACK)
    draw = ImageDraw.Draw(still)
    text(draw, (WIDTH // 2, 128), given.title, 64, INK, "Bold", "ma")
    if given.under:
        text(draw, (WIDTH // 2, 198), given.under, 30, PALE, "Regular", "ma")
    for number, line in enumerate(filter(None, given.foot.split("|"))):
        text(draw, (WIDTH // 2, TOP + 2 * tall + GAP + 26 + 34 * number), line, 26, PALE, "Regular", "ma")
    still = np.asarray(still)

    encoder = subprocess.Popen([FFMPEG, "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{WIDTH}x{HEIGHT}", "-r", str(RATE), "-i", "-", "-c:v", "libx264",
                                "-preset", "medium", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart", given.out], stdin=subprocess.PIPE)
    length = given.before + given.until
    for number in range(int(length * given.slow * RATE)):
        moment = number / RATE / given.slow
        time = moment - given.before
        canvas = still.copy()
        for row, one in enumerate(sides):
            top = TOP + row * (tall + GAP)
            canvas[top:top + tall] = one.at(int(moment * RATE))
        image = Image.fromarray(canvas)
        draw = ImageDraw.Draw(image, "RGBA")
        for row, one in enumerate(sides):
            top = TOP + row * (tall + GAP)
            tint = TINTS[one.name]
            draw.rectangle((0, top, 10, top + tall), fill=tint)
            text(draw, (34, top + 20), NAMES[one.name][0], 52, tint)
            text(draw, (36, top + 80), NAMES[one.name][1], 26, INK, "Regular")
            now = one.tick(time)
            if not given.plain and now is not None:
                color = GOOD if now < 25 else (255, 215, 90) if now < LIMIT else BAD
                text(draw, (36, top + 118), f"{now:.0f} мс" if now >= 10 else f"{now:.1f} мс", 76, color)
                text(draw, (40, top + 200), "на тик сервера", 26, INK, "Regular")
            if not given.plain:
                floor = top + tall
                draw.rectangle((0, floor - GRAPH, WIDTH, floor), fill=(0, 0, 0, 120))
                across = lambda at: (at + given.before) / length * WIDTH
                line = floor - LIMIT / scale * (GRAPH - 8)
                draw.line((0, line, WIDTH, line), fill=(255, 95, 85, 170), width=2)
                if row == 0:
                    text(draw, (WIDTH - 210, line - 30), "предел 50 мс", 22, (255, 140, 130), "Regular")
                seen = one.times <= time
                for at, busy in zip(one.times[seen], one.busy[seen]):
                    x = across(at)
                    draw.line((x, floor, x, floor - min(busy, scale) / scale * (GRAPH - 8)), fill=(*(tint if busy < LIMIT else BAD), 235), width=max(2, int(WIDTH / length / 20) - 1))
        note = given.note or (f"замедлено ×{given.slow:g}" if given.slow != 1 else "")
        if note:
            text(draw, (WIDTH - 40, TOP + 24), note, 26, INK, "Regular", "ra")
        encoder.stdin.write(np.asarray(image.convert("RGB")).tobytes())
    for line in card(given.card, still):
        for _ in range(int(RATE * 3.5)):
            encoder.stdin.write(line)
    encoder.stdin.close()
    encoder.wait()
    for one in sides:
        one.pipe.kill()
        after = one.busy[1:]
        print(f"{one.name}: сборка {one.busy[0]:.0f} мс, тик {statistics.fmean(after):.2f} мс, худший {after.max():.1f} мс")
    print(given.out, pathlib.Path(given.out).stat().st_size // 1024, "КБ")


def card(rows, still):
    """Последний кадр с итогом: «название:sable:dragonfly» через черту."""
    if not rows:
        return
    image = Image.new("RGB", (WIDTH, HEIGHT), BACK)
    draw = ImageDraw.Draw(image)
    text(draw, (WIDTH // 2, 300), "Итог", 84, INK, "Bold", "ma")
    for x, name in ((330, "sable"), (750, "dragonfly")):
        text(draw, (x, 460), NAMES[name][0], 46, TINTS[name], "Bold", "ma")
    for number, row in enumerate(rows.split("|")):
        label, theirs, ours = row.split(":")
        y = 570 + number * 190
        text(draw, (WIDTH // 2, y), label, 34, PALE, "Regular", "ma")
        text(draw, (330, y + 46), theirs, 72, INK, "Bold", "ma")
        text(draw, (750, y + 46), ours, 72, INK, "Bold", "ma")
    yield np.asarray(image).tobytes()


if __name__ == "__main__":
    main()
