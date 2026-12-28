"""Холст в точках интерфейса: шрифты игры и наш, плашки, верёвки, крылья."""
import functools
import json
import math
import pathlib

import numpy as np
from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
MOD = HERE.parents[1] / 'mod/src/client/resources/assets/dragonfly'
LANG = json.load(open(HERE.parents[1] / 'mod/src/main/resources/assets/dragonfly/lang/ru_ru.json', encoding='utf-8'))


@functools.lru_cache(None)
def font(name):
    """Знак → (точки, ширина, на сколько выше строки)."""
    glyphs = {' ': (None, 4, 0)}
    files = [(HERE / 'assets/font/include/default.json', HERE / 'assets/textures')] if name == 'default' else [(MOD / 'font/block.json', MOD / 'textures')]
    for path, root in files:
        for p in json.load(open(path, encoding='utf-8'))['providers']:
            if p['type'] != 'bitmap':
                continue
            im = np.asarray(Image.open(root / p['file'].split(':')[1]).convert('RGBA'))[..., 3] > 0
            rows = p['chars']
            ch, cw = im.shape[0] // len(rows), im.shape[1] // len(rows[0])
            for r, row in enumerate(rows):
                for c, char in enumerate(row):
                    if char == '\0' or char in glyphs:
                        continue
                    cell = im[r * ch:(r + 1) * ch, c * cw:(c + 1) * cw]
                    cols = np.nonzero(cell.any(0))[0]
                    w = cols[-1] + 1 if len(cols) else 0
                    glyphs[char] = (cell[:, :w], w + 1, 7 - p['ascent'])
    if name == 'block':
        return {**font('default'), **glyphs}
    return glyphs


def rgb(c):
    return np.array([(c >> 16 & 255) / 255, (c >> 8 & 255) / 255, (c & 255) / 255])


class Gui:
    def __init__(self, w, h, scale=3):
        self.w, self.h, self.scale = w, h, scale
        self.big = np.zeros((h * scale, w * scale, 3))

    def fill(self, x0, y0, x1, y1, c, a=1.0):
        s = self.scale
        x0, x1 = max(x0, 0), min(x1, self.w)
        y0, y1 = max(y0, 0), min(y1, self.h)
        if x0 < x1 and y0 < y1:
            part = self.big[round(y0 * s):round(y1 * s), round(x0 * s):round(x1 * s)]
            part[:] = part * (1 - a) + rgb(c) * a

    def grad(self, x0, y0, x1, y1, c0, c1, a0=1.0, a1=1.0):
        for y in range(y0, y1):
            t = (y - y0 + .5) / (y1 - y0)
            a = a0 + (a1 - a0) * t
            c = rgb(c0) * (1 - t) + rgb(c1) * t
            s = self.scale
            part = self.big[y * s:(y + 1) * s, max(x0, 0) * s:x1 * s]
            part[:] = part * (1 - a) + c * a

    def plate(self, x, y, w, h, c, a=1.0, cut=2, top=None, low=None):
        """Плашка со срезанными углами."""
        for i in range(h):
            k = max(cut - i, cut - (h - 1 - i), 0)
            self.fill(x + k, y + i, x + w - k, y + i + 1, c, a)
        if top is not None:
            self.fill(x + cut, y, x + w - cut, y + 1, top)
        if low is not None:
            self.fill(x + cut, y + h - 1, x + w - cut, y + h, low)

    def dots(self, mask, x, y, c, a=1.0):
        s = self.scale
        for r, q in zip(*np.nonzero(mask)):
            self.fill(x + q, y + r, x + q + 1, y + r + 1, c, a if np.isscalar(a) else a[r, q])

    def width(self, text, name='default'):
        f = font(name)
        return sum(f[ch][1] for ch in text if ch in f) - 1

    def text(self, x, y, text, c, name='default', a=1.0, shade=None, times=1):
        f = font(name)
        for ch in text:
            if ch not in f:
                print('нет знака', repr(ch))
                continue
            dots, w, up = f[ch]
            if dots is not None:
                for r, q in zip(*np.nonzero(dots)):
                    px, py = x + q * times, y + (r + up) * times
                    if shade is not None:
                        self.fill(px + times, py + times, px + 2 * times, py + 2 * times, shade, a)
                for r, q in zip(*np.nonzero(dots)):
                    px, py = x + q * times, y + (r + up) * times
                    self.fill(px, py, px + times, py + times, c, a)
            x += w * times
        return x

    def wrap(self, text, width, name='default'):
        lines, now = [], ''
        for word in text.split():
            longer = (now + ' ' + word).strip()
            if self.width(longer, name) > width and now:
                lines.append(now)
                now = word
            else:
                now = longer
        return lines + [now]

    def paste(self, pic, px, py, a=1.0):
        """Картинка в точках экрана."""
        h, w = pic.shape[:2]
        x0, y0 = max(px, 0), max(py, 0)
        x1, y1 = min(px + w, self.big.shape[1]), min(py + h, self.big.shape[0])
        part = self.big[y0:y1, x0:x1]
        src = pic[y0 - py:y1 - py, x0 - px:x1 - px]
        al = src[..., 3:4] * a
        part[:] = part * (1 - al) + src[..., :3] * al

    def save(self, path):
        Image.fromarray((np.clip(self.big, 0, 1) * 255 + .5).astype(np.uint8)).save(path)


def art(rows):
    """Рисунок буквами: строки → словарь буква → маска."""
    high, wide = len(rows), max(map(len, rows))
    out = {}
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch not in '. ':
                out.setdefault(ch, np.zeros((high, wide), bool))[y, x] = True
    return out


@functools.lru_cache(None)
def cube(name, size):
    """Блок, как в клетке инвентаря."""
    import voxel
    from voxel import Camera, Light, draw, mesh, show
    faces = mesh({(0, 0, 0): name}, lambda s, t, p: voxel.line((0x86 / 255, 0xc0 / 255, 0x55 / 255)))
    over = 4
    cam = Camera(math.radians(45), math.radians(30), (.5, .5, .5), size * .625 * over, (size * over, size * over))
    light = Light((.35, .9, .75), (1.5, 1.45, 1.35), (.5, .5, .5), (.45, .45, .45))
    pic, _ = draw(faces, [], cam, light, shadow=300)
    pic = show(pic)
    pic[..., :3] *= pic[..., 3:4]
    pic = pic.reshape(size, over, size, over, 4).mean((1, 3))
    pic[..., :3] /= np.maximum(pic[..., 3:4], 1e-4)
    return pic


def item(name, size):
    im = Image.open(HERE / 'assets/textures/item' / (name + '.png')).convert('RGBA').resize((size, size), Image.NEAREST)
    return np.asarray(im, float) / 255


def wing(length, width, seed=1, hind=False):
    """Крыло стрекозы точками: жилки, ячейки и тёмный глазок у конца. Возвращает (жилки, номер ячейки, глазок)."""
    rng = np.random.default_rng(seed)
    ys, xs = np.mgrid[0:width + 6, 0:length]
    t = xs / length
    lead = 2 + 1.5 * np.sin(np.clip(t, 0, 1) * math.pi) * (-1) + 1.2
    chord = width * (np.clip(t / .16, 0, 1) ** .7 * (.62 if not hind else .95) + (.38 if not hind else .05) * np.sin(np.clip(t, 0, 1) * math.pi) ** .8) * np.sqrt(np.clip((1 - t) / .16, 0, 1))
    inside = (ys >= lead) & (ys <= lead + chord) & (t < 1)
    # ячейки мельче к заднему краю и к концу
    sites = []
    for _ in range(4000):
        a, b = rng.random(), rng.random()
        x, y = a * length, 3 + b * width
        gap = 3.2 + 4.6 * (1 - b) + 2.2 * (1 - a)
        if all(((x - q[0]) / 1.35) ** 2 + (y - q[1]) ** 2 > gap ** 2 for q in sites):
            sites.append((x, y))
    sites = np.array(sites)
    d = ((xs[..., None] - sites[:, 0]) / 1.35) ** 2 + (ys[..., None] - sites[:, 1]) ** 2
    cell = d.argmin(-1)
    vein = np.zeros_like(inside)
    vein[:, 1:] |= cell[:, 1:] != cell[:, :-1]
    vein[1:, :] |= cell[1:, :] != cell[:-1, :]
    # тонкая жилка — в одну точку
    vein &= ~(np.roll(vein, 1, 0) & np.roll(vein, 1, 1) & np.roll(np.roll(vein, 1, 0), 1, 1))
    # продольные жилки
    for k in (.16, .34):
        y = np.round(lead + chord * k * (1 - .25 * t)).astype(int)
        for x in range(int(length * .9)):
            vein[min(y[0, x], ys.shape[0] - 1), x] = True
    edge = inside & ~(np.roll(inside, 1, 0) & np.roll(inside, -1, 0) & np.roll(inside, 1, 1) & np.roll(inside, -1, 1))
    top = inside & (ys < lead + 1.6)
    spot = inside & (t > .80) & (t < .875) & (ys >= lead + 1) & (ys < lead + 3.4)
    return (vein & inside) | edge | top, np.where(inside, cell, -1), spot


def film(phase):
    """Цвет тонкой плёнки: как у крыла или мыльного пузыря."""
    phase = np.asarray(phase, float)
    waves = np.array([1 / .62, 1 / .54, 1 / .46])
    return .5 + .5 * np.cos(2 * math.pi * (phase[..., None] * waves))
