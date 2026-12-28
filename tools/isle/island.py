"""Островок для живого примера: пруд, водопад с края, дерево, плот с фонарём."""
import math
import sys

import numpy as np
from PIL import Image

import voxel
from voxel import Camera, Light, draw, line, mesh, sample, show

R = 6.9
C = 7.5


def noise(x, z, seed=0):
    v = math.sin(x * 12.9898 + z * 78.233 + seed * 37.719) * 43758.5453
    return v - math.floor(v)


def smooth(x, z, seed=0):
    x0, z0 = math.floor(x), math.floor(z)
    fx, fz = x - x0, z - z0
    fx, fz = fx * fx * (3 - 2 * fx), fz * fz * (3 - 2 * fz)
    a = noise(x0, z0, seed) * (1 - fx) + noise(x0 + 1, z0, seed) * fx
    b = noise(x0, z0 + 1, seed) * (1 - fx) + noise(x0 + 1, z0 + 1, seed) * fx
    return a * (1 - fz) + b * fz


LEVEL = 8


def build():
    blocks = {}
    top = {}
    for x in range(16):
        for z in range(16):
            dx, dz = x - C, z - C
            angle = math.atan2(dz, dx)
            r = R + .55 * math.sin(3 * angle + .6) + .45 * math.sin(5 * angle + 2.1)
            d = math.hypot(dx, dz)
            if d > r:
                continue
            high = LEVEL
            # холмик в дальнем углу
            far = math.hypot(x - 4.2, z - 4.0)
            if far < 3.9:
                high += 1
            if far < 2.3:
                high += 1
            pond = ((x - 9.3) / 3.35) ** 2 + ((z - 9.1) / 3.35) ** 2
            wet = pond < 1
            # ручей к краю
            if x in (9, 10) and z >= 11:
                wet = True
            deep = 1.2 + 6.2 * max(1 - (d / r) ** 1.7, 0) + 1.8 * (smooth(x * .9, z * .9, 5) - .5)
            low = round(LEVEL - deep)
            if wet:
                bed = LEVEL - (2 if pond < .45 else 1)
                low = min(low, bed - 1)
                for y in range(bed, LEVEL + 1):
                    if y > bed - 1:
                        blocks[x, y, z] = 'water'
                high = bed - 1
            for y in range(low, high + 1):
                under = high - y
                if under == 0:
                    b = ('sand' if noise(x, z, 9) < .6 else 'gravel') if wet else 'grass_block'
                elif under <= 1 + (noise(x, z, 3) < .5):
                    b = 'dirt' if noise(x, y * 7 + z, 4) < .8 else 'coarse_dirt'
                else:
                    n = noise(x + y * 3, z - y * 5, 6)
                    b = 'stone' if n < .62 else 'andesite' if n < .78 else 'mossy_cobblestone' if n < .86 else 'cobblestone' if n < .95 else 'copper_ore' if n < .985 else 'lapis_ore'
                blocks[x, y, z] = b
            top[x, z] = high
            if noise(x, z, 12) < .3 and blocks.get((x, low, z)) and low < 5:
                blocks[x, low - 1, z] = 'pointed_dripstone[thickness=tip,vertical_direction=down]' if noise(x, z, 13) < .5 else 'hanging_roots'
    # деревце
    tx, tz = 4, 4
    ty = top[tx, tz] + 1
    for y in range(ty, ty + 4):
        blocks[tx, y, tz] = 'cherry_log[axis=y]'
    for dx in range(-3, 4):
        for dy in range(0, 4):
            for dz in range(-3, 4):
                q = (dx / 2.7) ** 2 + ((dy - .8) / 1.9) ** 2 + (dz / 2.7) ** 2 + .5 * noise(tx + dx, tz * 3 + dz + dy * 9, 21)
                p = (tx + dx, ty + 3 + dy, tz + dz)
                if q < 1.12 and p not in blocks and 0 <= p[0] < 16 and 0 <= p[2] < 16:
                    blocks[p] = 'cherry_leaves'
    # берег
    def grow(x, z, what):
        if (x, z) in top and blocks.get((x, top[x, z], z)) == 'grass_block' and (x, top[x, z] + 1, z) not in blocks:
            blocks[x, top[x, z] + 1, z] = what
    for x, z, h in ((6, 11, 3), (5, 10, 2), (12, 6, 2), (6, 12, 1)):
        for y in range(h):
            if (x, z) in top and blocks.get((x, top[x, z], z)) == 'grass_block':
                blocks[x, top[x, z] + 1 + y, z] = 'sugar_cane'
    for x in range(16):
        for z in range(16):
            n = noise(x, z, 31)
            if n < .16:
                grow(x, z, 'short_grass')
            elif n < .2:
                grow(x, z, 'poppy')
            elif n < .24:
                grow(x, z, 'cornflower')
            elif n < .28:
                grow(x, z, 'oxeye_daisy')
    for x, z in ((7, 10), (11, 7)):
        if blocks.get((x, LEVEL, z)) == 'water':
            blocks[x, LEVEL + 1, z] = 'lily_pad'
    # камень с мхом на пригорке
    if (8, 3) in top:
        blocks[8, top[8, 3] + 1, 3] = 'mossy_cobblestone'
    return blocks, top


def raft():
    b = {}
    for x in range(3):
        for z in range(5):
            if (x != 1) and z == 4:
                continue
            b[x, 0, z] = 'spruce_planks' if x == 1 else 'stripped_spruce_log[axis=z]'
    b[1, 1, 1] = 'spruce_fence'
    for x in range(3):
        for y in (2, 3):
            b[x, y, 1] = 'white_wool'
    b[1, 4, 1] = 'spruce_fence'
    b[1, 1, 4] = 'lantern[hanging=false]'
    b[2, 1, 3] = 'barrel[facing=up,open=false]'
    return b


GRASS = line((0x86 / 255, 0xc0 / 255, 0x55 / 255))
LILY = line((0x3a / 255, 0x9a / 255, 0x38 / 255))


def tint(state, tex, at):
    if state == 'lily_pad':
        return LILY
    if state.startswith('cherry'):
        return 1, 1, 1
    k = .92 + .16 * noise(at[0], at[2], 40)
    return GRASS * k


def water_faces(blocks, t=0.0):
    out = []
    H = 14 / 16

    def surface(f, u, v, w, sun, light):
        c = sample('block/water_still', w[:, 0] % 1, w[:, 2] % 1)[:, 0]
        wave = (c - .55)
        deep = np.asarray(f[5])
        base = line((.10, .46, .66))
        sky = light.sky * 1.1
        color = base[None] * (light.sky[None] * .8 + light.sun_color[None] * sun[:, None] * .55) + sky[None] * .10 + (light.sun_color * .16)[None] * (np.clip(wave * 6, 0, 1) * sun)[:, None]
        return np.concatenate([color, np.full((len(u), 1), .74)], 1)

    def fall(f, u, v, w, sun, light):
        c = sample('block/water_flow', (w[:, 0] + w[:, 2]) * .5 % 1, (-w[:, 1] * .5 + t) % 1)[:, 0]
        base = line((.42, .68, .80))
        color = base[None] * (light.sky[None] * .9 + light.sun_color[None] * (.35 + .4 * sun)[:, None]) + (np.clip(c - .5, 0, 1) * 1.6)[:, None] * light.sky[None] * .5
        return np.concatenate([color, (np.clip((w[:, 1] - 1.2) / 5.5, 0, 1) ** .8 * .82)[:, None]], 1)

    for (x, y, z), state in blocks.items():
        if state != 'water':
            continue
        if blocks.get((x, y + 1, z)) != 'water':
            pts = [(x, y + H, z), (x, y + H, z + 1), (x + 1, y + H, z + 1), (x + 1, y + H, z)]
            out.append((pts, [(0, 0), (0, 1), (1, 1), (1, 0)], 'block/water_still', (0, 1, 0), [1] * 4, (1, 1, 1), 0, True, surface))
    # водопад с края
    edge = max(z for (x, y, z), s in blocks.items() if s == 'water' and x in (9, 10))
    for x in (9, 10):
        if blocks.get((x, LEVEL, edge)) == 'water':
            for y in range(1, LEVEL + 1):
                hi = y + (H if y == LEVEL else 1)
                pts = [(x, hi, edge + 1.02), (x, y, edge + 1.02), (x + 1, y, edge + 1.02), (x + 1, hi, edge + 1.02)]
                out.append((pts, [(0, 0), (0, 1), (1, 1), (1, 0)], 'block/water_flow', (0, 0, 1), [1] * 4, (1, 1, 1), 0, True, fall))
    return out


def rigid(origin, middle, yaw, pitch, roll, scale=1.0):
    """Поворот вокруг середины и сдвиг."""
    cy, sy, cp, sp, cr, sr = math.cos(yaw), math.sin(yaw), math.cos(pitch), math.sin(pitch), math.cos(roll), math.sin(roll)
    m = np.array([[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]]) @ np.array([[1, 0, 0], [0, cp, -sp], [0, sp, cp]]) @ np.array([[cr, -sr, 0], [sr, cr, 0], [0, 0, 1]])
    mid, org = np.array(middle, float), np.array(origin, float)
    return lambda p: tuple(m @ (np.array(p, float) - mid) * scale + org), lambda n: tuple(m @ np.array(n, float))


DAY = dict(sun=(.55, .95, .28), sun_color=(2.55, 2.25, 1.75), sky=(.42, .55, .68), ground=(.30, .27, .20))
DAWN = dict(sun=(.75, .52, .05), sun_color=(3.0, 1.85, 1.0), sky=(.40, .46, .62), ground=(.34, .24, .20))
DUSK = dict(sun=(-.6, .5, .6), sun_color=(.35, .35, .62), sky=(.13, .16, .30), ground=(.06, .06, .10))


def picture(size, look=DAWN, scale=None, crate=True, lamps=True, yaw=math.radians(38), pitch=math.radians(27), over=2, center=(7.6, 7.2, 7.6)):
    blocks, top = build()
    faces = mesh(blocks, tint)
    place, spin = rigid((9.2, LEVEL + .62, 8.7), (1.5, .5, 2.4), math.radians(62), math.radians(3), math.radians(-4))
    faces += mesh(raft(), tint, place, spin)
    lamp = place((1.5, 1.35, 4.5))
    if crate:
        place, spin = rigid((11.6, 14.2, 5.6), (.5, .5, .5), .6, .5, .35)
        faces += mesh({(0, 0, 0): 'barrel[facing=up,open=false]'}, tint, place, spin)
    light = Light(**look, lamps=[(lamp, (3.4, 1.9, .75) if lamps else (0, 0, 0), 9)])
    w, h = size[0] * over, size[1] * over
    camera = Camera(yaw, pitch, center, (scale or size[1] / 17.5) * over, (w, h))
    pic, depth = draw(faces, water_faces(blocks), camera, light)
    pic = show(pic)
    pic[..., :3] *= pic[..., 3:4]
    small = pic.reshape(size[1], over, size[0], over, 4).mean((1, 3))
    small[..., :3] /= np.maximum(small[..., 3:4], 1e-4)
    return small


def clouds(size, look, scale, center, over=1, yaw=math.radians(38), pitch=math.radians(27), seed=4):
    """Облака коробками, как в игре, — внизу, под островом."""
    faces = []
    cell = 3.0
    def there(i, k):
        return smooth(i * .34 + 11, k * .34 + 5, seed) * .7 + smooth(i * .9, k * .9, seed + 1) * .3 > .56
    def tone(top):
        def paint(f, u, v, w, sun, light):
            c = np.asarray(light.sun_color) * (.34 if top else .16) + np.asarray(light.sky) * (.85 if top else .62)
            return np.concatenate([np.tile(c, (len(u), 1)), np.full((len(u), 1), .30 if top else .24)], 1)
        return paint
    y0, y1 = -9.0, -7.6
    for i in range(-22, 23):
        for k in range(-22, 23):
            if not there(i, k):
                continue
            x, z = i * cell, k * cell
            uv = [(0, 0), (0, 1), (1, 1), (1, 0)]
            faces.append(([(x, y1, z), (x, y1, z + cell), (x + cell, y1, z + cell), (x + cell, y1, z)], uv, 'block/white_wool', (0, 1, 0), [1] * 4, (1, 1, 1), 0, True, tone(True)))
            if not there(i, k + 1):
                faces.append(([(x, y1, z + cell), (x, y0, z + cell), (x + cell, y0, z + cell), (x + cell, y1, z + cell)], uv, 'block/white_wool', (0, 0, 1), [1] * 4, (1, 1, 1), 0, True, tone(False)))
            if not there(i + 1, k):
                faces.append(([(x + cell, y1, z + cell), (x + cell, y0, z + cell), (x + cell, y0, z), (x + cell, y1, z)], uv, 'block/white_wool', (1, 0, 0), [1] * 4, (1, 1, 1), 0, True, tone(False)))
    camera = Camera(yaw, pitch, center, scale * over, (size[0] * over, size[1] * over))
    pic, _ = draw([], faces, camera, Light(**look), shadow=64)
    pic[..., :3] /= np.maximum(pic[..., 3:4], 1e-4)
    pic = show(pic)
    return pic


if __name__ == '__main__':
    look = {'day': DAY, 'dawn': DAWN, 'dusk': DUSK}[sys.argv[1]]
    pic = picture((760, 820), look)
    back = {'day': ((.42, .66, .90), (.86, .94, .97)), 'dawn': ((.23, .42, .47), (1.0, .82, .62)), 'dusk': ((.05, .07, .16), (.33, .26, .40))}[sys.argv[1]]
    g = np.linspace(0, 1, 820)[:, None, None]
    sky = np.array(back[0]) * (1 - g) + np.array(back[1]) * g
    out = sky * (1 - pic[..., 3:4]) + pic[..., :3] * pic[..., 3:4]
    Image.fromarray((np.clip(out, 0, 1) * 255).astype(np.uint8)).save(sys.argv[2])
