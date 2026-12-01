"""Exercise real updater logic with only GitHub transport and UI replaced in a disposable install."""
import hashlib,json,pathlib,sqlite3,subprocess,sys,tempfile,zipfile
ROOT=pathlib.Path(__file__).resolve().parents[2]
PACKAGE=pathlib.Path(sys.argv[1]).resolve() if len(sys.argv)>1 else ROOT/'server/target/universal-candidate'
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
def next_release(output,version):
    output.mkdir()
    with zipfile.ZipFile(PACKAGE/'Otono-v95-Update.zip') as z:
        m=json.loads(z.read('release.json'));data={e['path']:z.read('files/'+e['path']) for e in m['files']}
    data['launcher/release-version.txt']=(version+'\n').encode();m['version']=version
    for e in m['files']:e['sha256']=hashlib.sha256(data[e['path']]).hexdigest()
    encoded=json.dumps(m,separators=(',',':')).encode();(output/'Otono-v95-Update.json').write_bytes(encoded)
    with zipfile.ZipFile(output/'Otono-v95-Update.zip','w',zipfile.ZIP_DEFLATED) as z:
        z.writestr('release.json',encoded)
        for name,value in data.items():z.writestr('files/'+name,value)
with tempfile.TemporaryDirectory(prefix='otono-universal-test-') as directory:
    work=pathlib.Path(directory);install=work/'install';archive=work/'old.zip'
    subprocess.run(['git','archive','--format=zip','-o',str(archive),'v0.3.0'],cwd=ROOT,check=True)
    with zipfile.ZipFile(archive) as z:z.extractall(install)
    with zipfile.ZipFile(PACKAGE/'Otono-v95-Launcher-Update.zip') as z:z.extractall(install)
    db=install/'server/data/kinoko.db';con=sqlite3.connect(db)
    con.execute('CREATE TABLE characters(id INTEGER PRIMARY KEY, name TEXT)');con.execute("INSERT INTO characters VALUES(1,'Retained Character')");con.commit();con.close()
    config=install/'config.yaml';config.write_text('# Preserve settings\nWORLD_NAME: My World\nEXP_RATE: 5\nQUEST_EXP_RATE: 9\n')
    custom=install/'custom notes/notes.txt';custom.parent.mkdir();custom.write_text('Keep this custom folder')
    readme=install/'README.md';readme.write_text('A locally edited README that must be backed up.');readme_before=sha(readme)
    jar=install/'server/target/server.jar';jar.parent.mkdir(parents=True);jar.write_bytes(b'old server build')
    protected={p:sha(p) for p in (db,config,custom)}
    future=work/'future';next_release(future,'v0.3.2')
    bad=work/'bad';bad.mkdir();m=json.loads((future/'Otono-v95-Update.json').read_text())
    m['version']='v0.3.3';m['files'].append({'path':'config.yaml','sha256':'0'*64})
    (bad/'Otono-v95-Update.json').write_text(json.dumps(m));(bad/'Otono-v95-Update.zip').write_bytes(b'must never download')
    source=(install/'launcher/Update-Otono.ps1').read_text();prefix,marker,_=source.rpartition('\ntry {');assert marker
    (install/'launcher/update-functions.ps1').write_text(prefix)
    test=install/'launcher/test-flow.ps1';test.write_bytes((ROOT/'launcher/packaging/test-universal-flow.ps1').read_bytes())
    subprocess.run(['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',str(test),'-First',str(PACKAGE),'-Future',str(future),'-Bad',str(bad)],check=True)
    for p,before in protected.items():assert sha(p)==before,'User data changed: '+str(p)
    assert any(sha(p)==readme_before for p in (install/'launcher/bin/backups').rglob('*') if p.is_file()),'Edited README was not backed up'
    with zipfile.ZipFile(jar) as z:assert 'kinoko/script/custom/MonsterBook.class' in z.namelist()
    assert (install/'launcher/release-version.txt').read_text().strip()=='v0.3.2'
    print('PASS: SQLite/config/custom folders preserved, local README backed up, Monster Book JAR installed.')
