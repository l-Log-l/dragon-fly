"""Файлы для авторов аддонов: python -X utf8 tools/maven.py

Складывает нынешнюю сборку (mod/gradle.properties) в ветку pages, а оттуда её раздаёт GitHub Pages: https://l-log-l.github.io/dragon-fly/maven
Публикуют тот же файл, что и в релизе, поэтому звать после tools/release.py и без правок между ними. Уже отданную версию не меняют: у авторов она в кэше.
"""
import hashlib
import pathlib
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

from release import API, REPO, call

ROOT = pathlib.Path(__file__).resolve().parent.parent
PAGES = ROOT / ".cache/pages"
SITE = f"https://{REPO.split('/')[0].lower()}.github.io/{REPO.split('/')[1]}"
FACE = f"""<!doctype html>
<html lang="ru">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width">
<title>Dragon Fly: файлы для аддонов</title>
<style>body {{ font: 1.1rem/1.6 system-ui, sans-serif; max-width: 42rem; margin: 4rem auto; padding: 0 1rem; color-scheme: light dark }}</style>
<h1>Dragon Fly: файлы для аддонов</h1>
<p>Здесь лежат файлы, которые скачивает Gradle. Руками они не нужны: как подключить их одной строкой, сказано
<a href="https://github.com/{REPO}/blob/main/docs/api.md">в руководстве</a>, а сам мод — <a href="https://github.com/{REPO}/releases">в релизах</a>.</p>
</html>
"""


def git(*words, at=PAGES):
    done = subprocess.run(["git", "-C", str(at), *words], capture_output=True, text=True, encoding="utf-8")
    if done.returncode:
        sys.exit(f"git {' '.join(words)}: {done.stderr.strip()}")
    return done.stdout.strip()


def branch():
    """Ветка pages отдельной папкой: своя история, ни одного файла мода."""
    if (PAGES / ".git").exists():
        return
    if subprocess.run(["git", "-C", str(ROOT), "ls-remote", "--exit-code", "origin", "pages"], capture_output=True).returncode == 0:
        git("fetch", "origin", "pages:pages", at=ROOT)
        git("worktree", "add", str(PAGES), "pages", at=ROOT)
    else:
        git("worktree", "add", "--orphan", "-b", "pages", str(PAGES), at=ROOT)


def fetched(url):
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "dragon-fly-release"}), timeout=60) as answer:
            return answer.read()
    except urllib.error.HTTPError:
        return None


def main():
    version = re.search(r"^version=(.+)$", (ROOT / "mod/gradle.properties").read_text(encoding="utf-8"), re.M)[1].strip()
    branch()
    place = PAGES / "maven/dev/dragonfly/dragonfly" / version
    if place.exists():
        sys.exit(f"{version} уже отдана: поднимите номер")
    done = subprocess.run(["bash", "tools/gradle.sh", ":publishDragonflyPublicationToPagesRepository", f"-Pmaven={(PAGES / 'maven').as_posix()}"],
            cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
    if done.returncode or not place.exists():
        sys.exit("Gradle: " + (done.stdout + done.stderr)[-2000:])
    # иначе Pages пропустит файлы через свой сборщик сайтов
    (PAGES / ".nojekyll").touch()
    (PAGES / "index.html").write_text(FACE, encoding="utf-8", newline="\n")
    git("add", "-A")
    git("commit", "-m", f"Dragon Fly {version}")
    git("push", "origin", "pages")
    if call("GET", f"{API}/repos/{REPO}/pages", absent=404) is None:
        call("POST", f"{API}/repos/{REPO}/pages", {"source": {"branch": "pages", "path": "/"}})
    file = next(place.glob("*-api.jar"))
    there, want = f"{SITE}/{file.relative_to(PAGES).as_posix()}", hashlib.sha256(file.read_bytes()).digest()
    for _ in range(40):
        got = fetched(there)
        if got and hashlib.sha256(got).digest() == want:
            return print(f"dev.dragonfly:dragonfly:{version} — {SITE}/maven")
        time.sleep(6)
    sys.exit(f"за четыре минуты не появилось: {there}")


if __name__ == "__main__":
    main()
