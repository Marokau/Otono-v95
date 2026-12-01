"""Exercise the real public update route on a disposable baseline; intercept only UI."""
import hashlib
import pathlib
import sqlite3
import subprocess
import tempfile
import zipfile

root = pathlib.Path(__file__).resolve().parents[2]
with tempfile.TemporaryDirectory(prefix="otono-online-update-") as directory:
    work = pathlib.Path(directory)
    archive = work / "baseline.zip"
    subprocess.run(["git", "archive", "--format=zip", "-o", str(archive), "v0.3.0"], cwd=root, check=True)
    install = work / "install"
    with zipfile.ZipFile(archive) as z:
        z.extractall(install)
    database = install / "server/data/kinoko.db"
    with sqlite3.connect(database) as db:
        db.execute("CREATE TABLE preserved_character(id INTEGER PRIMARY KEY, name TEXT)")
        db.execute("INSERT INTO preserved_character VALUES(1, 'Saved Character')")
    db.close()
    config = install / "config.yaml"
    config.write_text("# Preserve custom settings\nWORLD_NAME: My World\nEXP_RATE: 8\n", encoding="utf-8")
    protected = {p: hashlib.sha256(p.read_bytes()).hexdigest() for p in (database, config)}
    source = (root / "launcher/Update-Otono.ps1").read_text(encoding="utf-8")
    # Load the real functions without running the interactive top-level entrypoint.
    prefix, marker, _ = source.rpartition("\ntry {")
    assert marker
    (install / "launcher/updater-functions.ps1").write_text(prefix, encoding="utf-8")
    script = install / "launcher/check-online.ps1"
    script.write_text(r"""
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'updater-functions.ps1')
$script:confirmed=$false
$script:completed=$false
function Confirm-Update([string]$message) {
    if($message -notmatch '^Update Otono v0\.3\.0 to v\d+\.\d+\.\d+\? Your saved characters') { throw 'Incorrect confirmation text' }
    $script:confirmed=$true
    return $true
}
function Show-Info($message) {
    if($message -notmatch '^Updated to v\d+\.\d+\.\d+\. Reopen Otono.cmd to play\.$') { throw 'Unexpected completion message' }
    $script:completed=$true
}
$result=Online-Update (Current-Version)
if(!$result -or !$script:confirmed -or !$script:completed) { throw 'Online update did not complete' }
Write-Output ('Online confirmation, official download, SHA-256 check and installation passed: '+(Current-Version))
""", encoding="utf-8")
    subprocess.run(["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", str(script)], check=True)
    for path, before in protected.items():
        assert hashlib.sha256(path.read_bytes()).hexdigest() == before, "Saved state changed"
    print("Disposable SQLite and custom configuration preserved.")
