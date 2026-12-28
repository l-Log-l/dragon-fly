"""Дракон: сборка по описанию, поза, проба вида."""
import math
import pathlib
import sys

import numpy as np
from PIL import Image

from voxel import Camera, Light, draw, line, show

HERE = pathlib.Path(__file__).resolve().parent
COLORS = {'C': 0xe08a55, 'L': 0xf0a067, 'D': 0xa8552f, 'Y': 0xffd79a, 'P': 0x5fb79a, 'Q': 0x3a8a74, 'H': 0xf6ecd6, 'E': 0xffc65a, 'K': 0x16211f}


def read():
    parts, now = {}, None
    for row in (HERE / 'dragon.txt').read_text(encoding='utf-8').splitlines():
        if row.startswith('= '):
            name, parent, *at = row[2:].split()
            now = dict(parent=None if parent == '-' else parent, at=[float(v) for v in at], boxes=[])
            parts[name] = now
        elif row and now is not None:
            *box, color = row.split()
            now['boxes'].append(([float(v) for v in box], color))
    for name in list(parts):
        if name.endswith('L'):
            p = parts[name]
            other = p['parent']
            parts[name[:-1] + 'R'] = dict(parent=other[:-1] + 'R' if other.endswith('L') and other[:-1] + 'L' in parts else other, at=[-p['at'][0], *p['at'][1:]],
                                          boxes=[([-b[3], b[1], b[2], -b[0], b[4], b[5]], c) for b, c in p['boxes']])
    return parts


def rot(axis, a):
    c, s = math.cos(a), math.sin(a)
    return np.array({'x': [[1, 0, 0], [0, c, -s], [0, s, c]], 'y': [[c, 0, s], [0, 1, 0], [-s, 0, c]], 'z': [[c, -s, 0], [s, c, 0], [0, 0, 1]]}[axis])


def flight(t, strong=1.0, look=0.0):
    """Поза в полёте. t — доля взмаха: 0 — крылья вверху, 0,5 — внизу."""
    w = 2 * math.pi * t
    beat = math.cos(w)
    turns = {}
    # вниз крыло раскрыто, вверх — подобрано; кисть и палец запаздывают
    fold = max(math.sin(w - math.pi), 0)
    up = .28 + .62 * beat * strong
    lag = .30 * math.cos(w - .9) * strong
    tip = .42 * math.cos(w - 1.5) * strong
    turns['крылоL'] = rot('z', -up) @ rot('y', .10 + .22 * fold)
    turns['кистьL'] = rot('z', -lag - .25 * fold) @ rot('y', -.10 - .55 * fold)
    turns['палецL'] = rot('z', -tip - .1 * fold) @ rot('y', -.22 - .6 * fold)
    # тело поднимается, когда крылья идут вниз
    turns['тело'] = rot('x', -.10 + .05 * math.sin(w))
    turns['шея1'] = rot('x', -.55 + .06 * math.sin(w + .6)) @ rot('y', look * .3)
    turns['шея2'] = rot('x', .05 + .06 * math.sin(w + .3)) @ rot('y', look * .3)
    turns['голова'] = rot('x', .52 - .05 * math.sin(w)) @ rot('y', look * .4)
    turns['челюсть'] = rot('x', .12)
    turns['рогL'] = rot('x', .45) @ rot('y', .25)
    for i, k in enumerate(('хвост1', 'хвост2', 'хвост3', 'хвост4', 'кончик')):
        turns[k] = rot('x', .10 - .10 * i + .10 * math.sin(w - .7 * i)) @ rot('y', .10 * math.sin(w * .5 - .8 * i))
    turns['бедроL'] = rot('x', -.9)
    turns['лапаL'] = rot('x', .9)
    turns['плечоL'] = rot('x', .5)
    turns['кулакL'] = rot('x', -.2)
    return turns, .8 * math.sin(w)


def sitting(t):
    w = 2 * math.pi * t
    turns = {'тело': rot('x', -.62 + .02 * math.sin(w))}
    turns['шея1'] = rot('x', -.45)
    turns['шея2'] = rot('x', .35 + .03 * math.sin(w))
    turns['голова'] = rot('x', .75 - .03 * math.sin(w))
    turns['челюсть'] = rot('x', .03)
    turns['рогL'] = rot('x', .45) @ rot('y', .25)
    turns['крылоL'] = rot('z', -.95) @ rot('y', 1.0) @ rot('x', .3)
    turns['кистьL'] = rot('y', -2.2)
    turns['палецL'] = rot('y', 1.7)
    for i, k in enumerate(('хвост1', 'хвост2', 'хвост3', 'хвост4', 'кончик')):
        turns[k] = rot('x', (.62, .15, .05, 0, -.1)[i]) @ rot('y', (.2, .5, .6, .5, .3)[i] + .06 * math.sin(w - i))
    turns['бедроL'] = rot('x', .35)
    turns['лапаL'] = rot('x', .27)
    turns['плечоL'] = rot('x', .62)
    turns['кулакL'] = rot('x', 0)
    return turns, 0


def mirror(m):
    s = np.diag([-1, 1, 1])
    return s @ m @ s


def build(turns, place, spin, size):
    """Грани в мире: каждая коробка разбита на кубики, у каждого свой оттенок."""
    parts = read()
    frames = {}

    def frame(name):
        if name in frames:
            return frames[name]
        p = parts[name]
        m = turns.get(name)
        if m is None and name.endswith('R') and name[:-1] + 'L' in turns:
            m = mirror(turns[name[:-1] + 'L'])
        m = np.eye(3) if m is None else m
        if p['parent']:
            pm, po = frame(p['parent'])
        else:
            pm, po = np.eye(3), np.zeros(3)
        frames[name] = pm @ m, po + pm @ np.array(p['at'])
        return frames[name]

    out = []
    for name, p in parts.items():
        m, o = frame(name)
        for box, color in p['boxes']:
            a, b = np.array(box[:3]), np.array(box[3:])
            n = np.maximum(np.round(b - a).astype(int), 1)
            base = line([(COLORS[color] >> s & 255) / 255 for s in (16, 8, 0)])
            for axis in range(3):
                u, v = [i for i in range(3) if i != axis]
                for way in (0, 1):
                    nrm = np.zeros(3)
                    nrm[axis] = 1 if way else -1
                    for i in range(n[u]):
                        for j in range(n[v]):
                            q = np.zeros((4, 3))
                            q[:, axis] = b[axis] if way else a[axis]
                            us = [a[u] + (b[u] - a[u]) * k / n[u] for k in (i, i + 1)]
                            vs = [a[v] + (b[v] - a[v]) * k / n[v] for k in (j, j + 1)]
                            q[0, u], q[0, v] = us[0], vs[0]
                            q[1, u], q[1, v] = us[0], vs[1]
                            q[2, u], q[2, v] = us[1], vs[1]
                            q[3, u], q[3, v] = us[1], vs[0]
                            h = math.sin((a[0] + i * 3.1 + j * 7.7 + axis * 1.3 + way + sum(map(ord, name))) * 12.9898) * 43758.5453
                            k = .90 + .2 * (h - math.floor(h)) if color not in 'EK' else 1
                            pts = [place((m @ c + o) * size) for c in q]
                            out.append((pts, [(.5, .5)] * 4, 'block/white_concrete', spin(m @ nrm), [1] * 4, tuple(base * k * 1.12), .55 if color == 'E' else 0, True))
    return out


def shot(turns, lift, size, scale, yaw, pitch=math.radians(27), over=3, look=None):
    from island import DAWN
    look = look or DAWN
    r = rot('y', yaw)
    faces = build(turns, lambda p: tuple(r @ p + np.array([0, lift * .06, 0])), lambda n: tuple(r @ n), 1 / 16 * 1.0)
    cam = Camera(math.radians(38), pitch, (0, .1, 0), scale * over, (size[0] * over, size[1] * over))
    pic, _ = draw(faces, [], cam, Light(**look), soft=1.2, shadow=900)
    pic = show(pic)
    pic[..., :3] *= pic[..., 3:4]
    pic = pic.reshape(size[1], over, size[0], over, 4).mean((1, 3))
    pic[..., :3] /= np.maximum(pic[..., 3:4], 1e-4)
    return pic


if __name__ == '__main__':
    cells = []
    yaw = math.radians(38 + 60)
    for t in (0, .125, .25, .375, .5, .625, .75, .875):
        turns, lift = flight(t)
        cells.append(shot(turns, lift, (300, 230), 110, yaw))
    for a in (60, 100, -20, 150):
        turns, lift = sitting(0)
        cells.append(shot(turns, lift, (300, 230), 110, math.radians(38 + a)))
    small = [shot(flight(t)[0], 0, (72, 56), 27, yaw) for t in (0, .25, .5, .75)] + [shot(sitting(0)[0], 0, (72, 56), 30, math.radians(38 + a)) for a in (60, 100, -20, 150)]
    out = np.ones((230 * 3 + 60, 1200, 3)) * np.array([.10, .20, .18])
    for i, c in enumerate(cells):
        y, x = i // 4 * 230, i % 4 * 300
        part = out[y:y + 230, x:x + 300]
        part[:] = part * (1 - c[..., 3:4]) + c[..., :3] * c[..., 3:4]
    for i, c in enumerate(small):
        part = out[692:692 + 56, i * 90 + 10:i * 90 + 82]
        part[:] = part * (1 - c[..., 3:4]) + c[..., :3] * c[..., 3:4]
    Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8)).save('dragon.png')
