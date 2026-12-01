"""Build one complete update payload for all supported installs, plus the transition launcher."""
import argparse
import hashlib
import io
import json
import pathlib
import re
import subprocess
import tempfile
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[2]

def managed(name):
    if name == 'config.yaml' or name.startswith('game/'):
        return False
    if re.search(r'(?i)\.(?:db|sqlite3?|log|wz)(?:-wal|-shm|-journal)?$', name):
        return False
    return bool(re.fullmatch(r'(?:Otono\.cmd|README\.md|AGENTS\.md|\.git(?:attributes|ignore|modules))', name)
                or re.match(r'^(?:launcher/(?!bin(?:/|$))|server/(?:src/|data/(?:cash|reward|shop)/|\.mvn/)|client/(?:src/|external/|bin/|\.github/)|docs/).+', name)
                or re.fullmatch(r'(?:server|client)/[a-zA-Z0-9_.-]+', name))

def archive(ref):
    return zipfile.ZipFile(io.BytesIO(subprocess.check_output(['git','archive','--format=zip',ref], cwd=ROOT)))

def build(version, output, candidate=False):
    if not re.fullmatch(r'v\d+\.\d+\.\d+', version):
        raise ValueError('Use a release version such as v0.3.1.')
    if candidate:
        names=subprocess.check_output(['git','ls-files','--cached','--others','--exclude-standard'],cwd=ROOT,text=True).splitlines()
        files={n:(ROOT/n).read_bytes() for n in names if managed(n) and (ROOT/n).is_file()}
        files['launcher/release-version.txt']=(version+'\n').encode()
    else:
        with archive(version) as z:
            files={e.filename:z.read(e) for e in z.infolist() if not e.is_dir() and managed(e.filename)}
        if files['launcher/release-version.txt'].decode().strip()!=version:
            raise ValueError('Release tag and version marker differ.')
    historical=set()
    for tag in subprocess.check_output(['git','tag','--list','v*'],cwd=ROOT,text=True).splitlines():
        if not re.fullmatch(r'v\d+\.\d+\.\d+',tag):continue
        if tuple(map(int,tag[1:].split('.')))>=tuple(map(int,version[1:].split('.'))):continue
        with archive(tag) as z:historical.update(n for n in z.namelist() if not n.endswith('/') and managed(n))
    with tempfile.TemporaryDirectory(prefix='otono-release-') as directory:
        checkout=pathlib.Path(directory)
        for name,data in files.items():
            p=checkout/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(data)
        subprocess.run([str(checkout/'server/mvnw.cmd'),'-B','-ntp','-DskipTests','package'],cwd=checkout/'server',check=True)
        files['server/target/server.jar']=(checkout/'server/target/server.jar').read_bytes()
    manifest={'format':2,'minimum':'v0.2.1','version':version,
              'files':[{'path':n,'sha256':hashlib.sha256(data).hexdigest()} for n,data in sorted(files.items())],
              'remove':sorted(historical-set(files))}
    encoded=json.dumps(manifest,separators=(',',':')).encode()
    output.mkdir(parents=True,exist_ok=True)
    (output/'Otono-v95-Update.json').write_bytes(encoded)
    with zipfile.ZipFile(output/'Otono-v95-Update.zip','w',zipfile.ZIP_DEFLATED,compresslevel=5) as z:
        z.writestr('release.json',encoded)
        for name,data in files.items():z.writestr('files/'+name,data)
    with zipfile.ZipFile(output/'Otono-v95-Launcher-Update.zip','w',zipfile.ZIP_DEFLATED) as z:
        for name in ('launcher/Update-Otono.ps1','launcher/Check-for-Updates.cmd'):z.writestr(name,files[name])
    for name in ('Otono-v95-Update.json','Otono-v95-Update.zip','Otono-v95-Launcher-Update.zip'):
        p=output/name;print(name,hashlib.sha256(p.read_bytes()).hexdigest(),flush=True)

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('version');parser.add_argument('output',type=pathlib.Path)
    parser.add_argument('--candidate',action='store_true',help='Build reviewed working-tree files without changing tags.')
    args=parser.parse_args();build(args.version,args.output,args.candidate)
