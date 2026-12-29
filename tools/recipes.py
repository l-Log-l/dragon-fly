"""Вписывает в документы код из «Поваренной книги»: что читает автор аддона, то собирается и проверяется в игре.

python -X utf8 tools/recipes.py            вписать
python -X utf8 tools/recipes.py --check    только сверить; разошлось — код 1

Место для кода в документе — строка <!-- рецепт: ФАЙЛ кусок -->, а под ней блок кода. Кусок в файле стоит между //region имя и //endregion.
У .json из датапака, который читает сам Dragon Fly, берут весь файл, и имя куска не нужно. Каждый кусок кода книги должен быть где-нибудь показан.
Заодно проверяет ссылки документов внутрь себя и на соседние файлы, а имена вида Класс.метод — по mod/api.txt.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
BOOK = ROOT / "addons/cookbook/src"
SHOWN = [ROOT / "docs/api.md", ROOT / "docs/api-reference.md"]
WIDEST = 120
SPOT = re.compile(r"(<!-- рецепт: (\S+)(?: (\S+))? -->\n```\w+\n)(.*?)(```)", re.S)
REGION = re.compile(r"^[ \t]*//region (\S+)\n(.*?)^[ \t]*//endregion", re.S | re.M)


def even(text):
    """Без общего отступа и с пробелами вместо табуляции: в документе она вдвое шире."""
    lines = text.rstrip().split("\n")
    margin = min(len(line) - len(line.lstrip("\t")) for line in lines if line.strip())
    return "".join(re.sub(r"^\t+", lambda tabs: "    " * len(tabs[0]), line[margin:]).rstrip() + "\n" for line in lines)


def pieces():
    found = {}
    for file in sorted(BOOK.rglob("*")):
        if file.suffix == ".java":
            for name, text in REGION.findall(file.read_text(encoding="utf-8")):
                found[file.stem, name] = even(text)
        elif file.suffix == ".json" and "dragonfly" in file.parts and {"materials", "devices"} & set(file.parts):
            found[file.name, ""] = even(file.read_text(encoding="utf-8"))
    return found


def anchors(text):
    """Как их делает GitHub: строчными, без знаков, пробелы — дефисами."""
    heads = re.findall(r"^#+ (.+)$", re.sub(r"```.*?```", "", text, flags=re.S), re.M)
    return {re.sub(r"[^\w\- ]", "", re.sub(r"\[([^]]*)]\([^)]*\)", r"\1", head).lower()).replace(" ", "-") for head in heads}


def links(file, text):
    bare = re.sub(r"```.*?```", "", text, flags=re.S)
    for to in re.findall(r"]\(([^)\s]+)\)", bare):
        if "://" in to:
            continue
        path, _, spot = to.partition("#")
        there = (file.parent / path).resolve() if path else file
        if not there.exists():
            yield f"{file.name}: ссылка в никуда — {to}"
        elif spot and there.suffix == ".md" and spot not in anchors(there.read_text(encoding="utf-8")):
            yield f"{file.name}: нет такого раздела — {to}"


def known():
    """Открытые классы и что у них есть."""
    classes, now = {}, None
    for line in (ROOT / "mod/api.txt").read_text(encoding="utf-8").splitlines():
        if not line.startswith("\t"):
            now = classes.setdefault(re.search(r"dev\.dragonfly\.api\.(?:\w+\.)?([\w$]+)", line)[1].replace("$", "."), set())
        else:
            now.add(re.sub(r"\(.*", "", line).split()[-1].split(".")[-1])
    return classes


def names(file, text):
    classes = known()
    for owner, member in re.findall(r"`((?:[A-Z]\w+\.)?[A-Z]\w+)\.(\w+)", text):
        if owner in classes and member not in classes[owner] and f"{owner}.{member}" not in classes:
            yield f"{file.name}: в API нет {owner}.{member}"


def main(check):
    book, wrong = pieces(), []
    unseen = {piece for piece in book if piece[1]}
    for file in SHOWN:
        text = file.read_text(encoding="utf-8")

        def put(spot):
            piece = spot[2], spot[3] or ""
            if piece not in book:
                wrong.append(f"{file.name}: в книге нет куска {' '.join(piece)}")
                return spot[0]
            unseen.discard(piece)
            wrong.extend(f"{' '.join(piece)}: строка шире {WIDEST} — {line.strip()[:60]}…" for line in book[piece].split("\n") if len(line) > WIDEST)
            return spot[1] + book[piece] + spot[5]

        now = SPOT.sub(put, text)
        if now != text:
            if check:
                wrong.append(f"{file.name}: код разошёлся с книгой. Впишите: python -X utf8 tools/recipes.py")
            else:
                file.write_text(now, encoding="utf-8", newline="\n")
        wrong += [*links(file, now), *names(file, now)]
    wrong += [f"{' '.join(piece)}: в документах не показан" for piece in sorted(unseen)]
    print(*wrong, sep="\n") if wrong else print(f"рецепты: {len(book)}, документы с ними сходятся")
    return 1 if wrong else 0


if __name__ == "__main__":
    sys.exit(main("--check" in sys.argv))
