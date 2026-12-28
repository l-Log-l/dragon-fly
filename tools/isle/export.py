"""Переносит островок и плот из пробы в файлы мода."""
import io
import island

OUT = '../../mod/src/client/resources/assets/dragonfly/isle/'
KEYS = [('g', 'grass_block'), ('d', 'dirt'), ('c', 'coarse_dirt'), ('s', 'stone'), ('a', 'andesite'), ('k', 'cobblestone'), ('m', 'mossy_cobblestone'), ('o', 'copper_ore'), ('z', 'lapis_ore'),
        ('n', 'sand'), ('q', 'gravel'), ('w', 'water'), ('v', 'pointed_dripstone[thickness=tip,vertical_direction=down]'), ('r', 'hanging_roots'), ('t', 'cherry_log[axis=y]'),
        ('l', 'cherry_leaves[persistent=true]'), ('e', 'pink_petals[flower_amount=4]'), ('h', 'short_grass'), ('p', 'poppy'), ('b', 'cornflower'), ('y', 'oxeye_daisy'), ('i', 'sugar_cane'), ('f', 'lily_pad')]


def write(name, head, keys, blocks, size, up=0):
    letter = {v: k for k, v in keys}
    letter.update({v.split('[')[0]: k for k, v in keys if v.split('[')[0] not in letter})
    out = [head, '']
    used = {letter[b] if b in letter else letter[b.split('[')[0]] for b in blocks.values()}
    out += [f'{k} {v}' for k, v in keys if k in used]
    for y in range(size[1]):
        rows = []
        for z in range(size[2]):
            row = ''
            for x in range(size[0]):
                b = blocks.get((x, y - up, z))
                row += '.' if b is None else letter[b] if b in letter else letter[b.split('[')[0]]
            rows.append(row)
        if any(set(r) != {'.'} for r in rows):
            out += ['', f'= {y}'] + rows
    io.open(OUT + name, 'w', encoding='utf-8', newline='\n').write('\n'.join(out) + '\n')


blocks, top = island.build()
for x, z in ((3, 3), (5, 5), (5, 3), (3, 6), (6, 4)):
    at = (x, top[x, z] + 1, z)
    if blocks.get((x, top[x, z], z)) == 'grass_block' and blocks.get(at, 'short_grass') in ('short_grass', 'poppy', 'cornflower', 'oxeye_daisy'):
        blocks[at] = 'pink_petals[flower_amount=4]'
write('island.txt', '''Островок в настройках Dragon Fly. Буква — блок, как в команде /setblock; точка — воздух. Слои снизу вверх, «=» — который, вид сверху:
строка — с севера на юг, буквы — с запада на восток. Менять можно всё, в том числе ресурспаком: 16 на 16 и не выше 32.''', KEYS, blocks, (16, 32, 16), 1)
write('raft.txt', 'Плот на пруду. Устроен так же, как островок.', [('l', 'stripped_spruce_log[axis=z]'), ('p', 'spruce_planks'), ('f', 'spruce_fence'), ('w', 'white_wool'), ('b', 'barrel[facing=up,open=false]'), ('n', 'lantern[hanging=false]')],
      island.raft(), (3, 5, 5))
