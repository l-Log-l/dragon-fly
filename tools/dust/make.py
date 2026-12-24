"""Просчитывает клубы пыли: python tools/dust/make.py [ФАЙЛ.png]. Без файла — сразу в ресурсы мода. Нужны numpy, scipy и Pillow.

Каждый клуб — настоящий объём: кучка шаров, изъеденная шумом. По нему насквозь пропущен свет с трёх сторон, и в картинку записано, сколько его
дошло до глаза: красный — свет справа, зелёный — сверху, синий — слева, а прозрачность — сколько пыли на пути. Шейдер складывает их так, как стоит
солнце, поэтому один и тот же клуб верно освещён в любой час и с любой стороны (six-way lighting, только сторон меньше: остальные видны из этих).
По строкам — разные клубы, по столбцам — как такой клуб раздувается и тает."""
import pathlib
import sys

import numpy as np
from PIL import Image
from scipy.ndimage import map_coordinates, zoom

SHEET = pathlib.Path(__file__).resolve().parents[2] / 'mod/src/client/resources/assets/dragonfly/textures/effect/dust.png'
SIDE, KINDS, FRAMES = 48, 8, 8
# сколько бугорков на каждом бугре
SMALL = 5
# сколько оттенков у света: как у картинок самой игры, их немного
SHADES = 9


def noise(random, cells):
    """Гладкий шум по всему объёму, от −1 до 1; cells — сколько бугров поперёк."""
    grid = random.standard_normal((cells + 3,) * 3)
    at = np.linspace(1, cells + 1, SIDE)
    return map_coordinates(grid, np.meshgrid(at, at, at, indexing='ij'), order=3, mode='nearest') / 0.62


def rough(random, cells):
    """Шум из трёх октав в двух видах: переходя из одного в другой, он живёт, а не проявляется."""
    return [sum(noise(random, cells << i) * 0.62 ** i for i in range(3)) / 1.6 for _ in range(2)]


def ease(x, low, high):
    x = np.clip((x - low) / (high - low), 0, 1)
    return x * x * (3 - 2 * x)


def lit(dust, axis, forward):
    """Сколько света с этой стороны дошло до каждой точки: часть напрямую, часть — рассеявшись по дороге."""
    d = np.flip(dust, axis) if forward else dust
    way = np.cumsum(d, axis) - 0.5 * d
    way = np.flip(way, axis) if forward else way
    return 0.5 * np.exp(-way) + 0.5 * np.exp(-0.18 * way)


def puff(kind):
    random = np.random.default_rng(1000 + kind)
    line = ((np.arange(SIDE) + 0.5) / SIDE * 2 - 1) * 0.77
    x, y, z = np.meshgrid(line, line, line, indexing='ij')
    lumps = 26
    # шары лежат как в кочане цветной капусты: один большой внутри, поменьше — ровно по всему его краю, а на каждом из них ещё мельче
    turns = np.arange(lumps) * np.pi * (3 - np.sqrt(5)) + random.uniform(0, 6)
    high = 1 - 2 * (np.arange(lumps) + 0.5) / lumps
    way = np.stack([np.sqrt(1 - high ** 2) * np.cos(turns), high, np.sqrt(1 - high ** 2) * np.sin(turns)], 1) + random.normal(0, 0.16, (lumps, 3))
    middle, size = way * random.uniform(0.38, 0.56, lumps)[:, None] * (1, 0.88, 1), random.uniform(0.17, 0.29, lumps)
    out = np.repeat(way, SMALL, 0) + random.normal(0, 0.75, (lumps * SMALL, 3))
    out /= np.linalg.norm(out, axis=1)[:, None]
    middle = np.concatenate([[(0, 0, 0)], middle, np.repeat(middle, SMALL, 0) + out * 0.92 * np.repeat(size, SMALL)[:, None]])
    size = np.concatenate([[0.55], size, np.repeat(size, SMALL) * random.uniform(0.34, 0.52, lumps * SMALL)])
    swirl, grain = rough(random, 4), rough(random, 6)
    for frame in range(FRAMES):
        t = frame / (FRAMES - 1)
        turn = 1.3 * t
        bend = np.cos(turn) * swirl[0] + np.sin(turn) * swirl[1]
        fine = np.cos(1.6 * turn) * grain[0] + np.sin(1.6 * turn) * grain[1]
        grow = 0.76 + 0.24 * t ** 0.7
        shape = np.full(x.shape, -9.0)
        for (cx, cy, cz), r in zip(middle * grow, size * (0.84 + 0.16 * t)):
            shape = np.maximum(shape, 1 - np.sqrt((x - cx) ** 2 + (y - cy) ** 2 + (z - cz) ** 2) / r)
        # у самого края объёма облако редеет, и редеет неровно: иначе там остался бы ровный круг
        far = np.sqrt(x * x + y * y + z * z)
        shape = shape + (0.08 + 0.30 * t) * bend + (0.07 + 0.48 * t) * fine - 1.5 * ease(far, 0.46, 0.78)
        dust = ease(shape, 0.0, 0.45 + 0.5 * t) * (1 - ease(far, 0.70, 0.77)) * (7.5 - 4.5 * t) * 2 / SIDE
        seen = np.flip(np.cumsum(np.flip(dust, 2), 2), 2) - dust
        part = np.exp(-seen) * (1 - np.exp(-dust))
        thick = part.sum(2)
        yield t, thick, [(part * lit(dust, axis, forward)).sum(2) / np.maximum(thick, 1e-4) for axis, forward in ((0, True), (1, True), (0, False))]


def make():
    sheet = np.zeros((KINDS * SIDE, FRAMES * SIDE, 4))
    for kind in range(KINDS):
        for frame, (t, thick, lights) in enumerate(puff(kind)):
            cell = sheet[kind * SIDE:(kind + 1) * SIDE, frame * SIDE:(frame + 1) * SIDE]
            for channel, light in enumerate(lights):
                light = np.clip((light - 0.30) / 0.66, 0, 1)
                # края почти прозрачны, и свет там — как у ближайшей пыли, а не как у пустоты
                cell[..., channel] = np.flipud(np.round(light * (SHADES - 1)).T) / (SHADES - 1)
            cell[..., 3] = np.flipud(thick.T)
    return Image.fromarray(np.round(np.clip(sheet, 0, 1) * 255).astype(np.uint8), 'RGBA')


if __name__ == '__main__':
    out = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else SHEET
    out.parent.mkdir(parents=True, exist_ok=True)
    make().save(out, optimize=True)
    print(f'{out}: {out.stat().st_size / 1024:.0f} КБ')
