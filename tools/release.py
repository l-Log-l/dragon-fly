"""Релиз на GitHub: python tools/release.py ВЕРСИЯ ЗАМЕТКИ.md МОД.jar [ЕЩЁ.jar…]

Метка vВЕРСИЯ должна быть уже отправлена (`git tag`, `git push`). Версия с дефисом (alpha, beta) — предварительный релиз.
Входит тем же способом, что и `git push`: ключ отдаёт сам git, здесь он не хранится и не печатается.
"""
import hashlib
import json
import os
import pathlib
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

REPO = "l-Log-l/dragon-fly"
API = "https://api.github.com"


def key():
    quiet = {**os.environ, "GCM_INTERACTIVE": "never", "GIT_TERMINAL_PROMPT": "0"}
    ask = "protocol=https\nhost=github.com\nusername=" + REPO.split("/")[0] + "\n\n"
    told = subprocess.run(["git", "credential", "fill"], input=ask, capture_output=True, text=True, env=quiet)
    for line in told.stdout.splitlines():
        if line.startswith("password="):
            return line[len("password="):]
    sys.exit("git не знает входа в GitHub: сначала `git push` руками")


def call(method, url, body=None, kind="application/json", absent=None):
    """Ответ GitHub. absent — какой код значит «такого нет», а не ошибку: тогда None."""
    data = json.dumps(body).encode() if isinstance(body, (dict, list)) else body
    ask = urllib.request.Request(url, data, method=method, headers={
        "Authorization": "Bearer " + key(), "Accept": "application/vnd.github+json", "Content-Type": kind,
        "User-Agent": "dragon-fly-release", "X-GitHub-Api-Version": "2022-11-28"})
    try:
        with urllib.request.urlopen(ask, timeout=120) as answer:
            return json.loads(answer.read() or b"null")
    except urllib.error.HTTPError as error:
        if error.code == absent:
            return None
        sys.exit(f"{method} {url.split('?')[0]}: {error.code} {error.read().decode(errors='replace')[:400]}")


def release(version, notes, files):
    made = call("POST", f"{API}/repos/{REPO}/releases", {
        "tag_name": "v" + version, "name": version, "body": notes, "prerelease": "-" in version, "draft": True})
    # черновик виден всем только с файлами: до этого скачивать нечего
    for file in files:
        data = file.read_bytes()
        where = made["upload_url"].split("{")[0] + "?name=" + urllib.parse.quote(file.name)
        sent = call("POST", where, data, "application/java-archive")
        if sent["size"] != len(data) or sent.get("digest", "") not in ("", "sha256:" + hashlib.sha256(data).hexdigest()):
            sys.exit(f"{file.name} дошёл не целиком, релиз остался черновиком: {made['html_url']}")
    return call("PATCH", made["url"], {"draft": False})["html_url"]


if __name__ == "__main__":
    notes, *files = map(pathlib.Path, sys.argv[2:]) if len(sys.argv) > 3 else sys.exit(__doc__)
    if notes.suffix != ".md" or any(file.suffix != ".jar" or not file.is_file() for file in files):
        sys.exit(__doc__)
    print(release(sys.argv[1], notes.read_text(encoding="utf-8"), files))
