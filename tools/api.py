"""Открытые подписи Dragon Fly: python -X utf8 tools/api.py [--write | --since МЕТКА]

Всё, на что может опереться чужой мод, — публичное и protected в dev.dragonfly.api — записано в mod/api.txt. Без ключей сверяет с ним собранные
классы: что-то убыло или сменилось — чужие моды сломаются, прибыло — запишите. С --write записывает нынешнее, с --since показывает, что
сменилось с той метки: это идёт в заметки к сборке. Заодно следит, чтобы ни в одной подписи не было нутра: за пределы api оно не выходит.

Классы берёт из mod/build, поэтому сперва нужна сборка; собирали на снимке — BUILD=.cache/shot2/mod/build. tools/check.sh зовёт его сам.
"""
import pathlib
import os
import re
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LIST = ROOT / "mod" / "api.txt"
BUILD = pathlib.Path(os.environ.get("BUILD", ROOT / "mod" / "build"))
API = "dev.dragonfly.api"


def javap():
    home = os.environ.get("JAVA_HOME")
    tool = shutil.which("javap", path=str(pathlib.Path(home) / "bin")) if home else None
    tool = tool or shutil.which("javap") or next((str(one) for one in pathlib.Path("C:/Program Files/Java").glob("jdk-21*/bin/javap.exe")), None)
    return tool or sys.exit("нет javap: укажите JAVA_HOME")


def now():
    """Подписи собранного: строка на класс и по строке на всё, что в нём видно снаружи."""
    lines = []
    for side in ("main", "client"):
        classes = BUILD / "classes" / "java" / side
        names = sorted(str(file.relative_to(classes))[:-len(".class")].replace(os.sep, ".") for file in classes.glob("dev/dragonfly/api/**/*.class"))
        if not names:
            continue
        told = subprocess.run([javap(), "-protected", "-cp", str(classes), *names], capture_output=True, text=True, encoding="utf-8", check=True).stdout
        whose = None
        for line in told.splitlines():
            line = line.strip().rstrip(";")
            if line.endswith("{"):
                head = line[:-1].strip()
                # безымянные и закрытые классы чужому не назвать
                whose = head if re.match(r"(public|protected) ", head) else None
                if whose:
                    lines.append(whose)
            elif whose and line and line != "}" and line != "static {}" and not line.startswith("Compiled from"):
                lines.append("\t" + line)
    if not lines:
        sys.exit("собранных классов нет: сперва tools/gradle.sh classes")
    return lines


def marked(lines):
    """Те же строки, но у каждой впереди её класс: одинаковые методы разных классов не спутать."""
    whose, all_ = "", set()
    for line in lines:
        if line.startswith("\t"):
            all_.add(whose + ": " + line.strip())
        else:
            whose = re.search(r"(?:class|interface) ([\w.$]+)", line).group(1).removeprefix(API + ".")
            all_.add(line)
    return all_


def changes(old, new):
    old, new = marked(old), marked(new)
    return sorted(old - new), sorted(new - old)


def show(gone, come):
    for line in gone:
        print("  − " + line)
    for line in come:
        print("  + " + line)


def main():
    lines = now()
    inside = [line for line in lines if any(not name.startswith(API) for name in re.findall(r"dev\.dragonfly[\w.$]*", line))]
    if inside:
        print("API: наружу торчит нутро")
        show([], inside)
        return 1
    if "--since" in sys.argv:
        mark = sys.argv[sys.argv.index("--since") + 1]
        old = subprocess.run(["git", "show", mark + ":mod/api.txt"], capture_output=True, text=True, encoding="utf-8", cwd=ROOT)
        gone, come = changes(old.stdout.splitlines(), lines)
        print(f"API: с {mark} убыло {len(gone)}, прибыло {len(come)}")
        show(gone, come)
        return 0
    if "--write" in sys.argv:
        LIST.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
        print(f"API: записано, подписей {len(lines)}")
        return 0
    gone, come = changes(LIST.read_text(encoding="utf-8").splitlines() if LIST.exists() else [], lines)
    if gone or come:
        print(f"API: убыло или сменилось {len(gone)}, прибыло {len(come)}. Так и задумано — python -X utf8 tools/api.py --write, и об убывшем сказать в заметках к сборке")
        show(gone, come)
        return 1
    print(f"API: без перемен, подписей {len(lines)}")
    return 0


sys.exit(main())
