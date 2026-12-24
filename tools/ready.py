"""Помощник tools/ready.sh: собирает настоящий клиент Fabric под Linux и чинит проверочный модуль Fabric для готовой игры."""
import concurrent.futures
import json
import os
import re
import shutil
import sys
import urllib.request
import zipfile


def fetch(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'curl/8.9'}), timeout=60).read()


def allowed(rules):
    good = not rules
    for rule in rules or []:
        if rule.get('os', {}).get('name') in (None, 'linux'):
            good = rule['action'] == 'allow'
    return good


def client(loom, loader, at):
    """Библиотеки игры и загрузчика и список для -cp. Скачивается только то, чего ещё нет."""
    info = json.load(open(f'{loom}/mojang_minecraft_info.json', encoding='utf-8'))
    minecraft = info['id']
    profile = f'{at}/profile-{minecraft}-{loader}.json'
    if not os.path.exists(profile):
        open(profile, 'wb').write(fetch(f'https://meta.fabricmc.net/v2/versions/loader/{minecraft}/{loader}/profile/json'))
    wanted = {}

    def split(name):
        group, artifact, version, *kind = name.split(':')
        return group, artifact, version, '-' + kind[0] if kind else ''

    for library in json.load(open(profile, encoding='utf-8'))['libraries']:
        group, artifact, version, kind = split(library['name'])
        path = f"{group.replace('.', '/')}/{artifact}/{version}/{artifact}-{version}{kind}.jar"
        wanted[group, artifact, kind] = path, library['url'] + path
    for library in info['libraries']:
        if allowed(library.get('rules')) and 'artifact' in library['downloads']:
            group, artifact, _, kind = split(library['name'])
            # если библиотека есть и у загрузчика, берётся его: она новее
            wanted.setdefault((group, artifact, kind), (library['downloads']['artifact']['path'], library['downloads']['artifact']['url']))

    def get(one):
        path, url = f'{at}/libraries/{one[0]}', one[1]
        if not os.path.exists(path):
            os.makedirs(os.path.dirname(path), exist_ok=True)
            open(path + '.part', 'wb').write(fetch(url))
            os.rename(path + '.part', path)
        return path

    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        paths = list(pool.map(get, wanted.values()))
    game = f'{at}/minecraft-{minecraft}.jar'
    if not os.path.exists(game):
        shutil.copy(f'{loom}/minecraft-client.jar', game)
    open(f'{at}/classpath', 'w').write(':'.join(paths + [game]))


def gametest(source, out):
    """В готовой игре модуль не работает: в пометке GameTest имя перечисления переименовано вместе с полем, а Java ищет его по
    настоящему имени. Правится только копия для проверок, подпись файла при этом снимается."""
    with zipfile.ZipFile(source) as old, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as new:
        for entry in old.infolist():
            data = old.read(entry)
            if re.fullmatch(r'META-INF/[^/]*\.(SF|RSA|EC|DSA)', entry.filename):
                continue
            if entry.filename == 'META-INF/MANIFEST.MF':
                data = re.split(rb'\r?\n\r?\n', data)[0] + b'\r\n\r\n'
            if entry.filename.endswith('/v1/GameTest.class'):
                data, count = re.subn(rb'\x00\x0bfield_\d{5}', b'\x00\x04NONE', data)
                assert count == 1, 'пометка GameTest устроена иначе'
            new.writestr(entry, data)


{'client': client, 'gametest': gametest}[sys.argv[1]](*sys.argv[2:])
