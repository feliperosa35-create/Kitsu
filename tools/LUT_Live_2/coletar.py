"""Coleta local dos registros de vídeo do Kitsu LUT Live 2. Python 3.9+."""
import argparse
import csv
import io
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent / 'Sessoes'
DIRS = ('/sdcard/Download/KitsuProbe',
        '/sdcard/Android/data/io.github.feliperosa35_create.kitsu.livelutlab2/files/KitsuProbe')
NAME = re.compile(r'kitsu_lut_\d{8}_\d{6}_\d{3}\.txt')
KEYS = 't dt cam gl envio saida visor rec_p95_ms tela_p95_ms fps bps codec modo'.split()


def adb_path():
    for base in [os.getenv('ANDROID_HOME'), os.getenv('ANDROID_SDK_ROOT'),
                 Path.home()/'AppData/Local/Android/Sdk']:
        if base:
            file = Path(base)/'platform-tools/adb.exe'
            if file.is_file():
                return str(file)
    return shutil.which('adb')


def adb(*args):
    res = subprocess.run([ADB, *args], capture_output=True, timeout=15)
    if res.returncode:
        raise OSError(res.stderr.decode('utf8', 'replace').strip() or 'Falha ADB')
    return res.stdout


def table(raw):
    lines = raw.decode('utf8').splitlines()
    if not lines or not lines[-1].startswith('# fim ') or not any(
            line.startswith('# inicio ') and 'lut_live=2' in line for line in lines):
        return None
    stream = io.StringIO()
    writer = csv.writer(stream)
    writer.writerow(KEYS)
    for line in lines:
        if line.startswith('# video '):
            data = dict(re.findall(r'(\w+)=([^ ]+)',line))
            data['modo'] = line.partition(' modo=')[2]
            if not all(k in data for k in KEYS):
                continue
            if not all(re.fullmatch(r'\d+(\.\d+)?',data[k]) for k in KEYS[:-2]):
                continue
            writer.writerow([x if not x.startswith(('=', '+', '-', '@')) else "'"+x
                             for x in (data[k] for k in KEYS)])
    return stream.getvalue()


def save(root, name, raw):
    if not NAME.fullmatch(name) or len(raw)>4_000_000:
        return False
    target = root / (Path(name).stem + '.zip')
    if target.exists():
        return False
    data = table(raw)
    if data is None:
        return False
    root.mkdir(parents=True, exist_ok=True)
    part = target.with_suffix('.part')
    with ZipFile(part,'w',ZIP_DEFLATED) as z:
        z.writestr(name,raw)
        z.writestr('taxas.csv',data)
    part.replace(target)
    print('Salvo em',target,flush=True)
    return True


def collect():
    if adb('get-state').strip()!=b'device':
        raise OSError('Conecte e autorize um celular por USB.')
    found = 0
    for folder in DIRS:
        listed = adb('exec-out','ls','-1',folder).decode('utf8','replace')
        for name in listed.splitlines():
            if not NAME.fullmatch(name) or (ROOT/(Path(name).stem+'.zip')).exists():
                continue
            raw = adb('exec-out','cat',folder+'/'+name)
            found += int(save(ROOT,name,raw))
    return found


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--watch',action='store_true')
    args = parser.parse_args()
    ADB = adb_path()
    if not ADB:
        raise SystemExit('ADB ausente. Instale Android SDK Platform-Tools ou configure ANDROID_HOME.')
    print('Pasta de destino',ROOT,flush=True)
    previous = ''
    try:
        while True:
            try:
                collect()
                status = 'Conectado. Aguardando o fim de novos clipes.' if args.watch else 'Consulta concluida.'
            except (OSError,subprocess.TimeoutExpired,UnicodeError) as ex:
                status = 'Confira a conexao e a autorizacao USB. '+str(ex)
                if not args.watch:
                    raise SystemExit(status)
            if status != previous:
                print(status,flush=True)
                previous=status
            if not args.watch:
                break
            time.sleep(5)
    except KeyboardInterrupt:
        print('Coleta encerrada.')
