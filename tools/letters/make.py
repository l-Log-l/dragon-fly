"""Собирает шрифт мода: python tools/letters/make.py [ПРОБА.png]. Буквы и значки нарисованы точками в block.txt и icons.txt; отсюда —
картинка и описание для игры. С именем файла — только проба: слова этим шрифтом, посмотреть глазами. Нужен Pillow."""
import json
import pathlib
import sys

from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
ASSETS = HERE.parents[1] / 'mod/src/client/resources/assets/dragonfly'
# строк над заглавной и под ней, высота заглавной
ABOVE, CAP, BELOW = 3, 8, 2
# у значка своя клетка: они выше букв, а середина у них общая
ICON = 10
ACROSS = 16


def read(name):
    """Знаки из файла: имя рисунка → строки, помеченные «'» — над буквой, «,» — под ней."""
    glyphs, rows = {}, None
    for number, line in enumerate((HERE / name).read_text(encoding='utf-8').splitlines(), 1):
        if line.startswith('= '):
            rows = []
            glyphs[line[2:]] = rows
        elif line and rows is not None:
            if line.lstrip("',").strip('.#'):
                sys.exit(f'{name}:{number}: лишний знак')
            rows.append(line)
    return glyphs


def letter(name, rows):
    """Клетка буквы: заглавная стоит на своей строке, надстрочное — прямо над ней."""
    over, cap, under = ([row.lstrip("',") for row in rows if row[0] in marks] for marks in ("'", '.#', ','))
    if len(cap) != CAP or len(over) > ABOVE or len(under) > BELOW:
        sys.exit(f'Буква {name}: {len(over)}+{len(cap)}+{len(under)} строк')
    return [''] * (ABOVE - len(over)) + over + cap + under + [''] * (BELOW - len(under))


def icon(name, rows):
    if len(rows) > ICON:
        sys.exit(f'Значок {name}: выше {ICON}')
    top = (ICON - len(rows)) // 2
    return [''] * top + rows + [''] * (ICON - len(rows) - top)


def sheet(cells, high):
    wide = max(len(row) for cell in cells.values() for row in cell)
    picture = Image.new('RGBA', (wide * ACROSS, high * -(-len(cells) // ACROSS)))
    for at, cell in enumerate(cells.values()):
        for y, row in enumerate(cell):
            for x, dot in enumerate(row):
                if dot == '#':
                    picture.putpixel((at % ACROSS * wide + x, at // ACROSS * high + y), (255, 255, 255, 255))
    return picture


def lines(names):
    """По шестнадцать в строке; одному рисунку — одно имя, остальные повторят картинку ниже."""
    text = ''.join(names)
    return [text[at:at + ACROSS].ljust(ACROSS, '\0') for at in range(0, len(text), ACROSS)]


letters = {char: letter(names, rows) for names, rows in read('block.txt').items() for char in names.split()}
icons = {chr(int(name.split()[0], 16)): icon(name, rows) for name, rows in read('icons.txt').items()}


def sample(path):
    """Проба: что умеет шрифт, крупно, светлым по тёмному."""
    words = ['НАСТРОЙКИ DRAGON FLY', 'ЭФФЕКТЫ  УДАРЫ  КАРТИНКА', 'УРОНИТЬ ЯЩИК', 'МИР: ДВИЖЕНИЕ, ПРЕДЕЛЫ', 'СКОРОСТЬ И НАГРУЗКА', 'СЪЕШЬ ЕЩЁ ЭТИХ МЯГКИХ',
             'ФРАНЦУЗСКИХ БУЛОК, ДА', 'ВЫПЕЙ ЖЕ ЧАЮ! ЪЫЬ ЇЄҐЎ', 'THE QUICK BROWN FOX', 'JUMPS OVER THE LAZY DOG', '0123456789 32 768 100% №7', '«А» "Б" (В) + - = / ? & # …']
    picture = Image.new('RGBA', (260, 15 * len(words) + 16), (49, 50, 51, 255))

    def put(cell, x, y):
        for dy, row in enumerate(cell):
            for dx, dot in enumerate(row):
                if dot == '#':
                    picture.putpixel((x + dx, y + dy), (255, 255, 255, 255))
        return x + max(len(row.rstrip('.')) for row in cell) + 1

    for at, word in enumerate(words):
        x = 6
        for char in word:
            if char == ' ':
                x += 4
            elif char in letters:
                x = put(letters[char], x, 2 + at * 15)
            else:
                sys.exit('Нет буквы ' + char)
    x = 6
    for cell in icons.values():
        x = put(cell, x, 15 * len(words) + 2) + 4
    picture.resize((picture.width * 4, picture.height * 4), Image.NEAREST).save(path)


if len(sys.argv) > 1:
    sample(sys.argv[1])
else:
    font, textures = ASSETS / 'font', ASSETS / 'textures/font'
    font.mkdir(parents=True, exist_ok=True)
    textures.mkdir(parents=True, exist_ok=True)
    high = ABOVE + CAP + BELOW
    sheet(letters, high).save(textures / 'block.png', optimize=True)
    sheet(icons, ICON).save(textures / 'icons.png', optimize=True)
    (font / 'block.json').write_text(json.dumps({'providers': [
        {'type': 'space', 'advances': {' ': 4}},
        {'type': 'bitmap', 'file': 'dragonfly:font/block.png', 'height': high, 'ascent': ABOVE + CAP, 'chars': lines(letters)},
        {'type': 'bitmap', 'file': 'dragonfly:font/icons.png', 'height': ICON, 'ascent': ICON - 1, 'chars': lines(icons)},
        # чего здесь нет, то рисует сама игра
        {'type': 'reference', 'id': 'minecraft:default'},
    ]}, indent='\t') + '\n', encoding='utf-8', newline='\n')
    print(f'Букв {len(letters)}, значков {len(icons)}')
