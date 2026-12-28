"""Маленький рисовальщик блоков: модели игры, тень от солнца, затенение углов. Для проб вида — то же, что потом сделает видеокарта."""
import functools
import json
import math
import pathlib

import numpy as np
from PIL import Image

ASSETS = pathlib.Path(__file__).resolve().parent / 'assets'
DIRS = {'down': (0, -1, 0), 'up': (0, 1, 0), 'north': (0, 0, -1), 'south': (0, 0, 1), 'west': (-1, 0, 0), 'east': (1, 0, 0)}


@functools.lru_cache(None)
def texture(name):
    name = name.split(':')[-1]
    im = Image.open(ASSETS / 'textures' / (name + '.png')).convert('RGBA')
    im = im.crop((0, 0, im.width, im.width))
    return np.asarray(im, dtype=np.float32) / 255


@functools.lru_cache(None)
def model(name):
    """Детали модели вместе с картинками, родители уже подставлены."""
    data = json.loads((ASSETS / 'models' / (name.split(':')[-1] + '.json')).read_text(encoding='utf-8'))
    if 'parent' in data and 'builtin' not in data['parent']:
        parts, names = model(data['parent'])
    else:
        parts, names = None, {}
    return data.get('elements', parts), {**names, **data.get('textures', {})}


def picture(names, ref):
    while isinstance(ref, (str, dict)):
        if isinstance(ref, dict):
            ref = ref['sprite']
        if not ref.startswith('#'):
            return ref
        ref = names[ref[1:]]


def turn(p, axis, degrees, about):
    a = math.radians(degrees)
    c, s = math.cos(a), math.sin(a)
    x, y, z = (p[i] - about[i] for i in range(3))
    if axis == 'x':
        y, z = y * c - z * s, y * s + z * c
    elif axis == 'y':
        x, z = x * c + z * s, -x * s + z * c
    else:
        x, y = x * c - y * s, x * s + y * c
    return x + about[0], y + about[1], z + about[2]


@functools.lru_cache(None)
def quads(name, rx=0, ry=0):
    """Грани модели: четыре угла, их место на картинке, картинка, нормаль, сосед, который грань закрывает, крашеная ли."""
    parts, names = model(name)
    out = []
    for part in parts or []:
        a, b = part['from'], part['to']
        for side, face in part['faces'].items():
            x0, y0, z0, x1, y1, z1 = (v / 16 for v in (*a, *b))
            corners, uv = {
                'up': ([(x0, y1, z0), (x0, y1, z1), (x1, y1, z1), (x1, y1, z0)], (a[0], a[2], b[0], b[2])),
                'down': ([(x0, y0, z1), (x0, y0, z0), (x1, y0, z0), (x1, y0, z1)], (a[0], 16 - b[2], b[0], 16 - a[2])),
                'north': ([(x1, y1, z0), (x1, y0, z0), (x0, y0, z0), (x0, y1, z0)], (16 - b[0], 16 - b[1], 16 - a[0], 16 - a[1])),
                'south': ([(x0, y1, z1), (x0, y0, z1), (x1, y0, z1), (x1, y1, z1)], (a[0], 16 - b[1], b[0], 16 - a[1])),
                'west': ([(x0, y1, z0), (x0, y0, z0), (x0, y0, z1), (x0, y1, z1)], (a[2], 16 - b[1], b[2], 16 - a[1])),
                'east': ([(x1, y1, z1), (x1, y0, z1), (x1, y0, z0), (x1, y1, z0)], (16 - b[2], 16 - b[1], 16 - a[2], 16 - a[1])),
            }[side]
            u0, v0, u1, v1 = (v / 16 for v in face.get('uv', uv))
            uvs = [(u0, v0), (u0, v1), (u1, v1), (u1, v0)]
            k = face.get('rotation', 0) // 90
            uvs = uvs[k:] + uvs[:k]
            normal, cull = DIRS[side], face.get('cullface')
            cull = {'bottom': 'down', 'top': 'up'}.get(cull, cull)
            if 'rotation' in part:
                r = part['rotation']
                about = tuple(v / 16 for v in r['origin'])
                if 'axis' in r:
                    angle, axis = r['angle'], r['axis']
                    if r.get('rescale'):
                        k = 1 / math.cos(math.radians(angle))
                        scale = {'x': (1, k, k), 'y': (k, 1, k), 'z': (k, k, 1)}[axis]
                        corners = [tuple((p[i] - about[i]) * scale[i] + about[i] for i in range(3)) for p in corners]
                    corners = [turn(p, axis, angle, about) for p in corners]
                    normal = turn(normal, axis, angle, (0, 0, 0))
            for axis, angle in (('x', -rx), ('y', -ry)):
                if angle:
                    corners = [turn(p, axis, angle, (.5, .5, .5)) for p in corners]
                    normal = turn(normal, axis, angle, (0, 0, 0))
                    if cull:
                        d = turn(DIRS[cull], axis, angle, (0, 0, 0))
                        cull = next(k for k, v in DIRS.items() if max(abs(d[i] - v[i]) for i in range(3)) < .01)
            out.append((corners, uvs, picture(names, face['texture']), normal, DIRS[cull] if cull else None, 'tintindex' in face, part.get('light_emission', 0) / 15, part.get('shade', True)))
    return out


def shape(state):
    """`oak_log[axis=x]` → детали: имя модели и поворот."""
    name, _, props = state.partition('[')
    want = dict(p.split('=') for p in props.rstrip(']').split(',') if p)
    data = json.loads((ASSETS / 'blockstates' / (name + '.json')).read_text(encoding='utf-8'))

    def fits(when):
        if 'OR' in when:
            return any(fits(w) for w in when['OR'])
        if 'AND' in when:
            return all(fits(w) for w in when['AND'])
        return all(want.get(k, 'false') in str(v).lower().split('|') for k, v in when.items())

    picked = []
    if 'variants' in data:
        for key, value in data['variants'].items():
            if all(want.get(p.split('=')[0], p.split('=')[1]) == p.split('=')[1] for p in key.split(',') if p):
                picked.append(value)
                break
    else:
        picked = [part['apply'] for part in data['multipart'] if 'when' not in part or fits(part['when'])]
    picked = [v[0] if isinstance(v, list) else v for v in picked]
    return [(v['model'], v.get('x', 0), v.get('y', 0)) for v in picked]


shape = functools.lru_cache(None)(shape)
CLEAR = ('leaves', 'glass', 'water', 'lantern', 'fence', 'slab', 'stairs', 'cane', 'grass[', 'short_grass', 'fern', 'poppy', 'dandelion', 'cornflower', 'daisy', 'lily', 'vine', 'roots', 'dripstone',
         'carpet', 'trapdoor', 'chain', 'azalea', 'torch', 'petals', 'bush', 'tulip', 'orchid', 'allium', 'bluet', 'button', 'wall', 'bars', 'sign', 'campfire', 'ladder', 'rail', 'path', 'farmland', 'moss_carpet',
         'mushroom', 'candle', 'pot', 'banner', 'bell', 'rod', 'eyeblossom', 'tall', 'seagrass', 'door', 'lichen', 'waterfall')


def solid(state):
    return state is not None and (state in ('grass_block', 'moss_block') or not any(c in state for c in CLEAR))


def mesh(blocks, tint, place=lambda p: p, spin=lambda n: n, skip=()):
    """Грани постройки: пять чисел на угол и общее на грань."""
    out = []
    for (x, y, z), state in blocks.items():
        if state.startswith('water'):
            continue
        for name, rx, ry in shape(state):
            for corners, uvs, tex, normal, cull, tinted, glow, shade in quads(name, rx, ry):
                if cull:
                    other = blocks.get((x + cull[0], y + cull[1], z + cull[2]))
                    if solid(other) or other == state and 'glass' in state:
                        continue
                points, dark = [], []
                for px, py, pz in corners:
                    w = (x + px, y + py, z + pz)
                    dark.append(corner(blocks, w, normal) if shade else 1.0)
                    points.append(place(w))
                color = tint(state, tex, (x, y, z)) if tinted else (1, 1, 1)
                out.append((points, uvs, tex, spin(normal), dark, color, glow, shade))
    return out


def corner(blocks, p, n):
    """Сколько света видит угол: доля пустого в кубе перед ним."""
    free = 0
    base = [p[i] + n[i] * .5 for i in range(3)]
    axis = max(range(3), key=lambda i: abs(n[i]))
    if abs(n[axis]) < .99:
        return 1.0
    a, b = (i for i in range(3) if i != axis)
    full = 0
    for da in (-.5, .5):
        for db in (-.5, .5):
            q = list(base)
            q[a] += da * .98
            q[b] += db * .98
            if solid(blocks.get(tuple(math.floor(v) for v in q))):
                full += 1
    return (1.0, .8, .62, .5, .42)[full]


class Camera:
    def __init__(self, yaw, pitch, center, scale, size):
        cy, sy, cp, sp = math.cos(yaw), math.sin(yaw), math.cos(pitch), math.sin(pitch)
        self.right = np.array([cy, 0, -sy])
        self.back = np.array([sy * cp, sp, cy * cp])
        self.up = np.cross(self.back, self.right)
        self.center, self.scale, self.size = np.array(center, float), scale, size

    def view(self, p):
        d = np.asarray(p, float) - self.center
        return np.stack([self.size[0] / 2 + d @ self.right * self.scale, self.size[1] / 2 - d @ self.up * self.scale, d @ self.back], -1)


def raster(size, faces, camera, shade, depth, keep=None, blend=False):
    """Рисует грани с глубиной. `shade(face, u, v, world, dark)` → цвет с прозрачностью."""
    wide, high = size
    for face in faces:
        pts = np.array(face[0], float)
        s = camera.view(pts)
        x0, x1 = max(int(math.floor(s[:, 0].min())), 0), min(int(math.ceil(s[:, 0].max())) + 1, wide)
        y0, y1 = max(int(math.floor(s[:, 1].min())), 0), min(int(math.ceil(s[:, 1].max())) + 1, high)
        if x0 >= x1 or y0 >= y1:
            continue
        a, b, d = s[0], s[1], s[3]
        e1, e2 = b[:2] - a[:2], d[:2] - a[:2]
        det = e1[0] * e2[1] - e1[1] * e2[0]
        if abs(det) < 1e-6:
            continue
        gx, gy = np.meshgrid(np.arange(x0, x1) + .5, np.arange(y0, y1) + .5)
        qx, qy = gx - a[0], gy - a[1]
        t = (qx * e2[1] - qy * e2[0]) / det
        r = (qy * e1[0] - qx * e1[1]) / det
        z = a[2] + (b[2] - a[2]) * t + (d[2] - a[2]) * r
        inside = (t >= -1e-6) & (t <= 1 + 1e-6) & (r >= -1e-6) & (r <= 1 + 1e-6) & (z > depth[y0:y1, x0:x1])
        if not inside.any():
            continue
        yy, xx = np.nonzero(inside)
        t, r, z = t[inside], r[inside], z[inside]
        uv = np.array(face[1], float)
        u = uv[0, 0] + (uv[1, 0] - uv[0, 0]) * t + (uv[3, 0] - uv[0, 0]) * r
        v = uv[0, 1] + (uv[1, 1] - uv[0, 1]) * t + (uv[3, 1] - uv[0, 1]) * r
        world = pts[0] + (pts[1] - pts[0]) * t[:, None] + (pts[3] - pts[0]) * r[:, None]
        k = face[4]
        dark = (k[0] * (1 - t) + k[1] * t) * (1 - r) + (k[3] * (1 - t) + k[2] * t) * r
        color = shade(face, u, v, world, dark)
        if keep is None:
            ok = color[:, 3] > .3
            depth[yy[ok] + y0, xx[ok] + x0] = z[ok]
            continue
        if blend:
            al = color[:, 3:4]
            keep[yy + y0, xx + x0, :3] = keep[yy + y0, xx + x0, :3] * (1 - al) + color[:, :3] * al
            keep[yy + y0, xx + x0, 3] = keep[yy + y0, xx + x0, 3] * (1 - al[:, 0]) + al[:, 0]
        else:
            ok = color[:, 3] > .3
            keep[yy[ok] + y0, xx[ok] + x0, :3] = color[ok, :3]
            keep[yy[ok] + y0, xx[ok] + x0, 3] = 1
            depth[yy[ok] + y0, xx[ok] + x0] = z[ok]


def sample(tex, u, v):
    t = texture(tex)
    n = t.shape[0]
    return t[np.clip((v * n).astype(int), 0, n - 1), np.clip((u * n).astype(int), 0, n - 1)]


def line(c):
    return np.asarray(c, float) ** 2.2


class Light:
    """Солнце, небо, отсвет снизу и лампы."""

    def __init__(self, sun, sun_color, sky, ground, lamps=()):
        self.sun = np.array(sun, float) / np.linalg.norm(sun)
        self.sun_color, self.sky, self.ground, self.lamps = np.array(sun_color, float), np.array(sky, float), np.array(ground, float), lamps


def draw(faces, water, camera, light, soft=1.6, shadow=1100):
    wide, high = camera.size
    # тень: глубина со стороны солнца
    yaw, pitch = math.atan2(light.sun[0], light.sun[2]), math.asin(light.sun[1])
    eye = Camera(yaw, pitch, camera.center, shadow / 26, (shadow, shadow))
    far = np.full((shadow, shadow), -1e9)
    raster((shadow, shadow), faces, eye, lambda f, u, v, w, d: sample(f[2], u, v), far)
    rng = np.random.default_rng(3)
    taps = [(math.cos(i * 2.39996) * math.sqrt((i + .5) / 16), math.sin(i * 2.39996) * math.sqrt((i + .5) / 16)) for i in range(16)]

    def lit(world, normal):
        s = eye.view(world + np.asarray(normal) * .03)
        total = np.zeros(len(world))
        for tx, ty in taps:
            x = np.clip((s[:, 0] + tx * soft * 2).astype(int), 0, shadow - 1)
            y = np.clip((s[:, 1] + ty * soft * 2).astype(int), 0, shadow - 1)
            total += far[y, x] < s[:, 2] + .045
        return total / len(taps)

    def shade(face, u, v, world, dark):
        c = sample(face[2], u, v)
        n = np.asarray(face[3], float)
        base = line(c[:, :3]) * np.asarray(face[5], float)
        facing = max(float(n @ light.sun), 0) if face[7] else .75
        sun = lit(world, n if face[7] else np.array([0, 1, 0])) * facing
        up = n[1] * .5 + .5 if face[7] else .8
        glow = light.sky * up + light.ground * (1 - up)
        total = light.sun_color[None] * sun[:, None] + glow[None] * dark[:, None]
        for at, color, reach in light.lamps:
            to = np.asarray(at) - world
            r2 = (to ** 2).sum(1)
            ndl = np.clip((to @ n) / np.sqrt(r2 + 1e-9), 0, 1) if face[7] else np.full(len(world), .6)
            total = total + (np.asarray(color)[None] * (ndl * .85 + .15)[:, None] * (np.clip(1 - r2 / reach ** 2, 0, 1) ** 2 / (1 + r2 * .35))[:, None]) * (dark[:, None] * .5 + .5)
        total = np.maximum(total, face[6] * 2.2)
        return np.concatenate([base * total, c[:, 3:4]], 1)

    keep = np.zeros((high, wide, 4))
    depth = np.full((high, wide), -1e9)
    raster(camera.size, faces, camera, shade, depth, keep)
    if water:
        order = sorted(water, key=lambda f: camera.view(np.mean(f[0], 0))[2])
        raster(camera.size, order, camera, lambda f, u, v, w, d: f[8](f, u, v, w, lit(w, np.asarray(f[3])), light), depth, keep, True)
    return keep, depth


def show(linear):
    """Из линейного света — в то, что видит глаз."""
    rgb = linear[..., :3]
    rgb = rgb * (1 + rgb / 9) / (1 + rgb * .55) * 1.28
    return np.concatenate([np.clip(rgb, 0, 1) ** (1 / 2.2), linear[..., 3:4]], -1)
