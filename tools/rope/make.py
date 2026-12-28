"""Рисует верёвку: пряди для трубки и моток для руки. python -X utf8 tools/rope/make.py [ПРОБА.png]

Трубка — четыре грани по две точки, и развёртка у неё в восемь точек. Пряди косые и повторяются через четыре точки в обе стороны, поэтому рисунок
переходит с грани на грань и вдоль верёвки без шва. Рядом та же полоса бледнее и ещё одна, почти ровная: издали пряди мельче точки экрана и рябили бы.
"""
import math
import pathlib
import random
import sys

from PIL import Image

HERE = pathlib.Path(__file__).resolve().parents[2]
OUT = HERE / 'mod/src/main/resources/assets/dragonfly/textures'

LINE, DEEP, DARK, BASE, LIGHT, GLOW = (74, 52, 30), (104, 76, 44), (138, 105, 62), (174, 139, 86), (203, 171, 115), (223, 196, 143)
STRAND = [LIGHT, BASE, DARK, BASE]


def shade(color, by):
    return tuple(max(0, min(255, round(c * by))) for c in color)


def mix(a, b, part):
    return tuple(round(x + (y - x) * part) for x, y in zip(a, b))


def strands():
    """32×32: пряди, пряди вполсилы, ровная и ещё раз ровная."""
    chance = random.Random(7)
    image = Image.new('RGB', (32, 32))
    mean = tuple(round(sum(c[k] for c in STRAND) / 4) for k in range(3))
    for y in range(32):
        for x in range(8):
            color = shade(STRAND[(x + y) % 4], 1 + chance.uniform(-0.05, 0.05))
            if chance.random() < 0.05:
                # выбившееся волокно
                color = GLOW
            image.putpixel((x, y), color)
            image.putpixel((x + 8, y), mix(color, mean, 0.55))
            image.putpixel((x + 16, y), mix(color, mean, 0.9))
            image.putpixel((x + 24, y), mean)
    return image


def coil():
    """Моток 16×16: два витка один в другом, сверху перехвачены, снизу свисает свободный конец."""
    names = {'L': LINE, 'K': DARK, 'B': BASE, 'I': LIGHT, 'G': GLOW}
    middle, thick = 7.5, 0.85
    body = {}
    for y in range(16):
        for x in range(16):
            dx, dy = x + 0.5 - middle, y + 0.5 - middle
            far, turn = math.hypot(dx, dy), math.atan2(dy, dx)
            # ближний из двух витков
            radius, tone, phase = min(((6.5, 0.95, 0), (4.2, 1.03, 1.5)), key=lambda loop: abs(far - loop[0]))
            off = far - radius
            if abs(off) < thick:
                # свет сверху и чуть слева
                light = 1 - 0.16 * (dx * 0.45 + dy * 0.9) / radius
                body[x, y] = shade(STRAND[int((turn / math.tau * 24 + off + phase) % 4)], tone * light)
            elif abs(off) < thick + 0.55:
                body[x, y] = DEEP
    for x, y, color in [(12, 12, BASE), (13, 13, LIGHT), (14, 13, DARK), (13, 14, DARK), (14, 14, LIGHT), (15, 15, DARK), (14, 15, BASE), (15, 14, BASE)]:
        body[x, y] = color
    for y, row in enumerate(['LIKBL', 'LGIKL', 'LKGIL', 'LIKGL', 'LBIKL']):
        for x, name in enumerate(row):
            body[x + 6, y] = names[name]
    image = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    for (x, y), color in body.items():
        # край темнее, а нижний правый — ещё темнее, как у вещей самой игры
        edge = any((x + a, y + b) not in body for a, b in ((1, 0), (-1, 0), (0, 1), (0, -1)))
        image.putpixel((x, y), (mix(color, LINE, 0.75 if x + y > 15 else 0.5) if edge else color) + (255,))
    return image


def main():
    pictures = {'entity/rope.png': strands(), 'item/rope.png': coil()}
    for name, image in pictures.items():
        (OUT / name).parent.mkdir(parents=True, exist_ok=True)
        image.save(OUT / name, optimize=True)
    if len(sys.argv) > 1:
        sheet = Image.new('RGB', (32 * 16 + 24 + 16 * 24, 32 * 16), (120, 130, 140))
        sheet.paste(pictures['entity/rope.png'].resize((512, 512), Image.NEAREST), (0, 0))
        big = pictures['item/rope.png'].resize((384, 384), Image.NEAREST)
        sheet.paste(big, (536, 0), big)
        small = pictures['item/rope.png'].resize((48, 48), Image.NEAREST)
        sheet.paste(small, (536, 420), small)
        sheet.save(sys.argv[1])


main()
