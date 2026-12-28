import math
import sys

import numpy as np

import dragon
from kit import LANG, Gui, art, cube, film, item, rgb

W, H, S = 640, 360, 3
# пруд, медь, парусина, янтарь
DEEP, SHEET, CARD, OVER, SEAM, LINE = 0x0a1614, 0x10211d, 0x1a342e, 0x24483f, 0x0c1a17, 0x2f584d
CREAM, SAGE, MOSS = 0xf6ecd6, 0xa9bfae, 0x6f8c7f
COPPER, COPPER_L, COPPER_D, COPPER_INK = 0xe08a55, 0xf7b07c, 0x8e4526, 0x36160b
AMBER, PATINA, PATINA_D = 0xffc65a, 0x5fb79a, 0x2d6a58
ROPE, ROPE_D = 0xe9cf9b, 0xb08d57


FLY = ['..ww.......ww..',
       '.wwww..e..wwww.',
       'wwwwwwwbwwwwwww',
       '.wwwwwwbwwwwww.',
       '...wwwwbwwww...',
       '.wwwwwwbwwwwww.',
       'wwwwww.t.wwwwww',
       '.wwww..t..wwww.',
       '.......t.......',
       '.......t.......',
       '.......t.......']


def sky(g):
    top, mid, low = rgb(0x1d4a55), rgb(0x6fa59b), rgb(0xffcf9c)
    h, w = g.big.shape[:2]
    t = (np.arange(h) / h)[:, None, None]
    g.big[:] = np.where(t < .55, top + (mid - top) * (t / .55), mid + (low - mid) * ((t - .55) / .45))
    # солнце за дымкой
    y, x = np.mgrid[0:h, 0:w]
    d = np.hypot(x - w * .93, (y - h * .80)) / h
    g.big += np.exp(-(d / .30) ** 2)[..., None] * np.array([.32, .18, .04])


def button(g, x, y, w, text, face=COPPER, light=COPPER_L, edge=COPPER_D, ink=COPPER_INK, h=22, icon=None):
    g.plate(x, y + 2, w, h, edge, cut=2)
    g.plate(x, y, w, h - 2, face, cut=2)
    g.fill(x + 2, y, x + w - 2, y + 1, light)
    tw = g.width(text, 'block')
    g.text(x + (w - tw) // 2, y + (h - 2 - 8) // 2 + 0, text, ink, 'block')


def block(g, x, y, w=12, h=12, on=True, lamp=True):
    """Ручка-гирька: медная, если трогали; в патине — обычная."""
    face, light, edge = (COPPER, COPPER_L, COPPER_D) if on else (0x7fa394, 0xa7c4b6, 0x3f6156)
    g.plate(x, y + 2, w, h, edge, cut=1)
    g.plate(x, y, w, h - 1, face, cut=1)
    g.fill(x + 1, y, x + w - 1, y + 1, light)
    g.fill(x, y + 1, x + 1, y + h - 2, light, .5)


def slider(g, x, y, w, part, usual=None, over=False):
    own = usual is None or abs(usual - part) > .02
    """Верёвка между двумя колышками и груз на ней: прогиб — как у настоящей, наибольший посередине."""
    most = 5
    k = x + 3 + part * (w - 6)
    sag = most * 4 * part * (1 - part)
    for q in range(x + 1, x + w - 1):
        t = (q - x) / max(k - x, 1e-3) if q < k else (x + w - q) / max(x + w - k, 1e-3)
        yy = y + round(sag * min(t, 1))
        twist = (q // 2) % 2
        if q < k:
            top, low = (ROPE, ROPE_D) if twist else (ROPE_D, ROPE)
        else:
            top, low = (0x4f7264, 0x36554a) if twist else (0x36554a, 0x4f7264)
        g.fill(q, yy, q + 1, yy + 1, top)
        g.fill(q, yy + 1, q + 1, yy + 2, low)
        g.fill(q, yy + 2, q + 1, yy + 3, 0x000000, .22)
    for q in (x - 1, x + w - 2):
        g.fill(q, y - 3, q + 3, y + 6, COPPER_D)
        g.fill(q, y - 3, q + 3, y - 2, COPPER_L)
        g.fill(q, y - 2, q + 1, y + 5, COPPER)
    if usual is not None and abs(usual - part) > .02:
        u = x + 3 + usual * (w - 6)
        t = (u - x) / (k - x) if u < k else (x + w - u) / (x + w - k)
        yy = y + round(sag * t)
        g.fill(round(u) - 1, yy - 1, round(u) + 2, yy + 3, CREAM)
        g.fill(round(u) - 1, yy + 2, round(u) + 2, yy + 3, ROPE_D)
    g.fill(round(k) - 6, y + round(sag) + 9, round(k) + 6, y + round(sag) + 10, 0x000000, .25)
    block(g, round(k) - 6, y + round(sag) - 5, on=own)


def switch(g, x, y, on, own=False):
    g.plate(x, y + 2, 30, 9, 0x07100e, cut=1)
    if on:
        g.plate(x + 1, y + 3, 28, 7, AMBER, cut=1)
        g.fill(x + 2, y + 3, x + 28, y + 4, 0xffe7a8)
    block(g, x + 18 if on else x, y, 12, 12, own)
    cx = x + 18 if on else x
    g.fill(cx + 4, y + 4, cx + 8, y + 8, 0xfff0b8 if on else 0x35544a)
    if on:
        g.fill(cx + 4, y + 4, cx + 8, y + 5, 0xffffff)


TAIL = ['.....................#........#.......#......#.....#...................',
        '....................###......###.....###....###...###..............#...',
        '-----------------------------------------------------------------####..',
        '-----------------------------------------------------------------######',
        '.................................................................####..',
        '...................................................................#...']


def heading(g, x, y, w, text):
    e = g.text(x, y, text, AMBER, 'block')
    a = art(TAIL)
    n = len(TAIL[0])
    g.fill(e + 6, y + 3, x + w - n, y + 5, LINE)
    g.dots(a['-'], x + w - n, y + 1, LINE)
    g.dots(a['#'], x + w - n, y + 1, 0x4d8272)


def card(g, x, y, w, h, over=False):
    g.plate(x, y, w, h, OVER if over else CARD, .94, cut=2)
    g.fill(x + 2, y, x + w - 2, y + 1, 0x3c6e60 if over else 0x28493f)
    g.fill(x + 2, y + h - 1, x + w - 2, y + h, SEAM)


def put(g, pic, x, y, a=1.0):
    big = np.kron(pic, np.ones((g.scale, g.scale, 1)))
    g.paste(big, round(x * g.scale), round(y * g.scale), a)


def main(path):
    g = Gui(W, H, S)
    sky(g)
    from island import DAWN, clouds, picture
    g.paste(clouds((W * S, H * S), DAWN, S * 13.4, (7.6 - 8.6, 8.0, 7.6 + 7.0)), 0, 0)
    isle = picture((250 * S, 330 * S), DAWN, scale=S * 13.4, center=(7.6, 8.0, 7.6), crate=False)
    g.paste(isle, 404 * S, 14 * S)
    # дракон с ящиком
    from voxel import Camera, Light, draw, mesh, show
    from island import rigid, tint
    r = dragon.rot('y', math.radians(38 - 62)) @ dragon.rot('z', .10)
    turns, _ = dragon.flight(.02)
    faces = dragon.build(turns, lambda p: tuple(r @ p), lambda n: tuple(r @ n), .205)
    under = r @ np.array([0, -5.2, .6]) * .205
    place, spin = rigid(under + np.array([0, -.42, 0]), (.5, .5, .5), .9, .06, .08, .95)
    faces += mesh({(0, 0, 0): 'barrel[facing=up,open=false]'}, tint, place, spin)
    over = 3
    cam = Camera(math.radians(38), math.radians(27), (0, 0, 0), 13.4 * S * over, (150 * S * over, 110 * S * over))
    pic, _ = draw(faces, [], cam, Light(**DAWN), shadow=1400)
    pic = show(pic)
    pic[..., :3] *= pic[..., 3:4]
    pic = pic.reshape(110 * S, over, 150 * S, over, 4).mean((1, 3))
    pic[..., :3] /= np.maximum(pic[..., 3:4], 1e-4)
    g.paste(pic, 486 * S, 44 * S)

    # лист
    X, Y, WW, HH = 12, 40, 412, 312
    g.plate(X, Y, WW, HH, SHEET, .90, cut=4)
    g.fill(X + 4, Y, X + WW - 4, Y + 1, 0x4d8272, .9)
    g.fill(X + 4, Y + HH - 1, X + WW - 4, Y + HH, 0x07100e)
    nav = 122
    # шапка: знак и имя
    g.text(38, 11, 'DRAGON FLY', CREAM, 'block', shade=0x12302f, times=2)
    e = 38 + g.width('DRAGON FLY', 'block') * 2
    g.text(e + 10, 19, 'настройки', 0xd9ecdf, shade=0x12302f)
    # назад
    g.plate(10, 8, 18, 18, SHEET, .90, cut=2)
    arrow = art(['...#', '..#.', '.#..', '#...', '.#..', '..#.', '...#'])['#']
    g.dots(arrow, 16, 13, CREAM)
    g.dots(arrow, 17, 13, CREAM)

    # разделы
    y = Y + 10
    tabs = [('note_block', LANG['settings.dragonfly.effects'], True), ('grass_block[snowy=false]', LANG['settings.dragonfly.world'], False), ('comparator', LANG['settings.dragonfly.speed'], False)]
    for name, label, on in tabs:
        if on:
            g.plate(X + 6, y, nav - 4, 26, OVER, .95, cut=2)
            g.fill(X + nav + 2 - 6, y + 2, X + nav + 2, y + 24, OVER, .95)
        pic = item('comparator', 16 * S) if name == 'comparator' else cube(name, 16 * S)
        g.paste(pic, (X + 15) * S, (y + 5 - (1 if on else 0)) * S)
        g.text(X + 36, y + 9, label if g.width(label) < 74 else 'Звук и эффекты', CREAM if on else SAGE)
        y += 28
    sit = dragon.shot(dragon.sitting(0)[0], 0, (34 * S, 28 * S), 13.5 * S, math.radians(38 + 75), over=4)
    g.paste(sit, (X - 13) * S, (Y - 12) * S)
    y += 6
    g.text(X + 15, y, 'АДДОНЫ', MOSS)
    y += 12
    for name, label in (('oak_log[axis=y]', 'Деревья'), ('white_wool', 'Ветер')):
        g.paste(cube(name, 16 * S), (X + 15) * S, (y + 5) * S)
        g.text(X + 36, y + 9, label, SAGE)
        y += 28

    # содержимое
    x, w = X + nav + 8, WW - nav - 8 - 14
    y = Y + 12
    g.text(x, y, LANG['settings.dragonfly.effects'].upper(), CREAM, 'block')
    y += 13
    for line in g.wrap(LANG['settings.dragonfly.effects.description'], w):
        g.text(x, y, line, SAGE)
        y += 10
    y += 8
    heading(g, x, y, w, 'ЗВУК')
    y += 15

    def setting(key, value=None, on=None, usual=None, over=False, shown=None):
        nonlocal y
        lines = g.wrap(LANG[f'setting.dragonfly.{key}.description'], w - 16 - (40 if on is not None else 0))
        high = 9 + 11 + 10 * len(lines) + (18 if value is not None else 4)
        card(g, x, y, w, high, over)
        g.text(x + 8, y + 7, LANG[f'setting.dragonfly.{key}'], CREAM)
        for i, line in enumerate(lines):
            g.text(x + 8, y + 18 + 10 * i, line, SAGE)
        if value is not None:
            t = shown or f'{round(value * 100)}%'
            g.text(x + w - 8 - g.width(t), y + 7, t, AMBER if usual is not None and abs(usual - value) > .02 else CREAM)
            slider(g, x + 9, y + high - 14, w - 18, value, usual, over)
        if on is not None:
            switch(g, x + w - 38, y + 8, on)
            t = 'вкл' if on else 'выкл'
        y += high + 4

    setting('volume', .62, usual=1.0, over=True)
    setting('echo', on=True)
    y += 5
    heading(g, x, y, w, 'УДАРЫ')
    y += 15
    setting('shake', .35, usual=1.0)
    setting('dust', 1.0, usual=1.0)
    # край листа
    g.grad(X + nav, Y + HH - 14, X + WW - 2, Y + HH - 1, SHEET, SHEET, 0, .95)
    # полоса прокрутки
    g.fill(X + WW - 8, Y + 8, X + WW - 5, Y + HH - 8, 0x07100e, .8)
    g.fill(X + WW - 8, Y + 8, X + WW - 5, Y + 128, PATINA)

    # островок: кнопка
    button(g, 462, 326, 130, LANG['screen.dragonfly.drop'].upper())
    g.save(path)


main(sys.argv[1])
