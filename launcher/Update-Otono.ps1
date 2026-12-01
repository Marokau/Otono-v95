param([string]$Package)
$ErrorActionPreference = 'Stop'
# Windows PowerShell may inherit a PowerShell 7 module path from the calling terminal.
$nativeModules = Join-Path $PSHOME 'Modules'
if (($env:PSModulePath -split ';') -notcontains $nativeModules) { $env:PSModulePath = $nativeModules + ';' + $env:PSModulePath }
Set-StrictMode -Version 2
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Windows.Forms
$root = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$bin = Join-Path $PSScriptRoot 'bin'
$pending = Join-Path $bin 'update-pending.json'
$versionFile = Join-Path $PSScriptRoot 'release-version.txt'
$repo = 'Marokau/Otono-v95'

function Show-Info($message) {
    [void][Windows.Forms.MessageBox]::Show($message,'Otono updates','OK','Information')
}
function Managed-Path([string]$relative,[switch]$ValidateOnly) {
    $owned = $relative -match '^(Otono\.cmd|README\.md|AGENTS\.md|\.git(attributes|ignore|modules))$' -or
        $relative -match '^(launcher/(?!bin(?:/|$))|server/(src/|data/(cash|reward|shop)/|\.mvn/)|client/(src/|external/|bin/|\.github/)|docs/).+' -or
        $relative -match '^(server|client)/[a-zA-Z0-9_.-]+$' -or $relative -eq 'server/target/server.jar'
    if (!$owned) { throw "Unmanaged update path: $relative" }
    if ($relative -match '(?i)(^|/)(\.git|\.{1,2}|con|prn|aux|nul|com[1-9]|lpt[1-9])(/|\.|$)|[\\:\x00-\x1f<>|"?*]|[ .](/|$)|//|/$|\.(sqlite3?|db)(-wal|-shm|-journal)?$' -or
        $relative -match '^(server|client)/(data|bin|target|src|external)$') { throw "Invalid update path: $relative" }
    if ($ValidateOnly) { return $relative }
    return Safe-Path $relative
}
function Safe-Path([string]$relative) {
    $full=[IO.Path]::GetFullPath((Join-Path $root $relative))
    if (!$full.StartsWith($root+'\',[StringComparison]::OrdinalIgnoreCase)) { throw "Path outside installation: $relative" }
    for ($p=$full; $p -ne $root; $p=[IO.Path]::GetDirectoryName($p)) {
        if (Test-Path -LiteralPath $p) {
            if ((Get-Item -Force -LiteralPath $p).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Linked path in installation: $p" }
        }
    }
    return $full
}
function File-Hash($file) {
    $stream=[IO.File]::OpenRead($file)
    $sha=[Security.Cryptography.SHA256]::Create()
    try { return [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-','').ToLowerInvariant() }
    finally { $sha.Dispose();$stream.Dispose() }
}
function Matches($file,$hash,[bool]$textFile) {
    if (![IO.File]::Exists($file)) { return $false }
    if ((File-Hash $file) -eq $hash) { return $true }
    if (!$textFile) { return $false }
    # Git for Windows may check out text files with CRLF.
    $encoding = New-Object Text.UTF8Encoding($false,$true)
    try { $s=$encoding.GetString([IO.File]::ReadAllBytes($file)) } catch { return $false }
    $sha=[Security.Cryptography.SHA256]::Create()
    try { return [BitConverter]::ToString($sha.ComputeHash($encoding.GetBytes($s.Replace([string][char]13+[char]10,[string][char]10)))).Replace('-','').ToLowerInvariant() -eq $hash }
    finally { $sha.Dispose() }
}
function Current-Version {
    if (Test-Path -LiteralPath $versionFile) {
        $v=[IO.File]::ReadAllText($versionFile).Trim()
        if ($v -notmatch '^v\d+\.\d+\.\d+$') { throw 'Invalid installed release version.' }
        return $v
    }
    if ((Matches (Join-Path $root 'server/src/main/java/kinoko/script/custom/JobAdvancement.java') '9689caaa76b5dfcc385bef642eb371a2dac0c9da44adc0fa752a0f56a66c1ebd' $true) -and
        (Matches (Join-Path $root 'launcher/OtonoLauncher.cs') '804c2c5b53036fddd89723c9407354d7e4d35f2a8756aafac651c424ce04e909' $true)) { return 'v0.2.1' }
    throw 'Could not identify this installation. Run the updater from the launcher folder of an Otono release.'
}
function Require-Stopped {
    foreach ($name in 'server','setup') {
        $session=Join-Path $bin "$name-session.txt"
        if (Test-Path -LiteralPath $session) {
            $s=[IO.File]::ReadAllText($session).Split('|')
            $p=Get-Process -Id ([int]$s[0]) -ErrorAction SilentlyContinue
            if ($p -and $p.StartTime.ToUniversalTime().Ticks -eq [long]$s[1]) { throw "Close this installation's $name window, then try again." }
        }
    }
    foreach ($p in Get-Process -Name MapleStory,Kinoko -ErrorAction SilentlyContinue) {
        if ($p.Path -and $p.Path.StartsWith($root+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'Close the game before applying the update.' }
    }
    foreach ($relative in 'game/MapleStory.exe','game/MapleStory/MapleStory.exe') {
        $exe=Safe-Path $relative
        if ([IO.File]::Exists($exe)) {
            try { $f=[IO.File]::Open($exe,'Open','Read','None');$f.Dispose() } catch { throw 'Close this installation''s game before applying the update.' }
        }
    }
    # Also catches a Java server started directly without a launcher session file.
    $jar=Safe-Path 'server/target/server.jar'
    if ([IO.File]::Exists($jar)) {
        try { $f=[IO.File]::Open($jar,'Open','ReadWrite','None');$f.Dispose() } catch { throw 'Close the server before applying the update; its JAR is in use.' }
    }
}
function Destination($rel) {
    if ($rel -cmatch '^game/(MapleStory/)?Kinoko\.(exe|dll)$') { return Safe-Path $rel }
    return Managed-Path $rel
}
function Restore-Update {
    if (!(Test-Path -LiteralPath $pending)) { return }
    $journal=Get-Content -Raw -LiteralPath $pending | ConvertFrom-Json
    if ($journal.id -notmatch '^[a-f0-9]{32}$') { throw 'Invalid update recovery folder.' }
    $work=Safe-Path ("launcher/bin/update-"+$journal.id)
    foreach ($entry in $journal.files) {
        $dest=Destination $entry.path
        if ($entry.index -notmatch '^\d+$') { throw 'Invalid recovery entry.' }
        if ($entry.existed) {
            $backup=Safe-Path ("launcher/bin/update-"+$journal.id+"/old/"+$entry.index)
            if (![IO.File]::Exists($dest) -or (File-Hash $dest) -ne (File-Hash $backup)) { [IO.File]::Copy($backup,$dest,$true) }
        } elseif ([IO.File]::Exists($dest)) { [IO.File]::Delete($dest) }
    }
    [IO.File]::Delete($pending)
    [IO.Directory]::Delete($work,$true)
}
function Read-ReleaseManifest($text) {
    $m=$text | ConvertFrom-Json
    if ($m.format -ne 2 -or $m.version -notmatch '^v\d+\.\d+\.\d+$' -or $m.minimum -notmatch '^v\d+\.\d+\.\d+$') { throw 'Invalid release manifest.' }
    if (@($m.files).Count -eq 0) { throw 'Empty release manifest.' }
    $seen=@{}
    foreach ($file in $m.files) {
        $rel=[string]$file.path
        [void](Managed-Path $rel -ValidateOnly)
        if ($seen.ContainsKey($rel) -or $file.sha256 -notmatch '^[a-f0-9]{64}$') { throw 'Invalid or duplicate release entry.' }
        $seen[$rel]=$true
    }
    if (!$seen.ContainsKey('server/target/server.jar') -or !$seen.ContainsKey('launcher/release-version.txt') -or !$seen.ContainsKey('launcher/Update-Otono.ps1')) { throw 'Incomplete release manifest.' }
    foreach ($rel in @($m.remove)) {
        [void](Managed-Path $rel -ValidateOnly)
        if ($seen.ContainsKey($rel) -or $rel -eq 'launcher/release-version.txt') { throw 'Conflicting obsolete file entry.' }
        $seen[$rel]=$true
    }
    return $m
}
function Apply-UniversalPackage($archive,$current,$expectedVersion,$expectedManifestHash) {
    Require-Stopped
    $id=[guid]::NewGuid().ToString('N')
    $work=Safe-Path ('launcher/bin/update-'+$id)
    [void][IO.Directory]::CreateDirectory((Join-Path $work 'old'))
    $plan=New-Object Collections.ArrayList
    $seen=@{}
    function Plan-FullFile($rel,$source,$hash) {
        $dest=Destination $rel
        if ($seen.ContainsKey($rel)) { throw "Duplicate update entry: $rel" }
        $seen[$rel]=$true
        if ([IO.Directory]::Exists($dest)) { throw "A folder occupies $rel" }
        $exists=[IO.File]::Exists($dest)
        if ($hash -and $exists -and (File-Hash $dest) -eq $hash) { return }
        if (!$hash -and !$exists) { return }
        $idx=$plan.Count
        if ($exists) { [IO.File]::Copy($dest,(Join-Path $work "old/$idx")) }
        [void]$plan.Add(@{path=$rel;source=$source;index=$idx;existed=$exists})
    }
    try {
        $zip=[IO.Compression.ZipFile]::OpenRead($archive)
        try {
            $entry=$zip.GetEntry('release.json')
            if (!$entry) { throw 'Missing release manifest.' }
            $manifest=Join-Path $work 'release.json'
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$manifest)
            if ($expectedManifestHash -and (File-Hash $manifest) -ne $expectedManifestHash) { throw 'Release metadata differs from the verified manifest.' }
            $m=Read-ReleaseManifest ([IO.File]::ReadAllText($manifest))
            if ([version]$current.Substring(1) -lt [version]$m.minimum.Substring(1) -or [version]$current.Substring(1) -gt [version]$m.version.Substring(1) -or ($expectedVersion -and $m.version -cne $expectedVersion)) { throw 'This installation is outside the supported release range.' }
            $n=0
            # The version marker is installed last, after the runnable server and all other files.
            foreach ($file in @($m.files | Sort-Object @{Expression={if($_.path -eq 'launcher/release-version.txt'){1}else{0}}})) {
                $rel=[string]$file.path;$payload=$zip.GetEntry("files/$rel")
                if (!$payload) { throw "Missing update file: $rel" }
                $source=Join-Path $work ('new-'+($n++))
                [IO.Compression.ZipFileExtensions]::ExtractToFile($payload,$source)
                if ((File-Hash $source) -cne $file.sha256) { throw "Checksum mismatch: $rel" }
                if ($rel -eq 'launcher/release-version.txt' -and [IO.File]::ReadAllText($source).Trim() -cne $m.version) { throw 'Inconsistent release marker.' }
                Plan-FullFile $rel $source $file.sha256
                if ($rel -cmatch '^client/bin/(Kinoko\.(?:exe|dll))$') {
                    $name=$Matches[1];$game='game'
                    if (![IO.File]::Exists((Join-Path $root 'game/MapleStory.exe')) -and [IO.File]::Exists((Join-Path $root 'game/MapleStory/MapleStory.exe'))) { $game='game/MapleStory' }
                    if ([IO.File]::Exists((Join-Path $root "$game/MapleStory.exe"))) { Plan-FullFile "$game/$name" $source $file.sha256 }
                }
            }
            foreach ($rel in @($m.remove)) { Plan-FullFile $rel $null $null }
        } finally { $zip.Dispose() }
        Require-Stopped
        $plan=@($plan | Sort-Object @{Expression={if($_.path -eq 'launcher/release-version.txt'){1}else{0}}})
        $journal=@{id=$id;files=@($plan | Select-Object -Property @{n='path';e={$_.path}},@{n='index';e={$_.index}},@{n='existed';e={$_.existed}})}
        [IO.File]::WriteAllText((Join-Path $work 'journal.json'),($journal | ConvertTo-Json -Depth 4))
        [IO.File]::Move((Join-Path $work 'journal.json'),$pending)
        try {
            foreach ($entry in $plan) {
                $dest=Destination $entry.path
                if ($entry.source) { [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest));[IO.File]::Copy($entry.source,$dest,$true) }
                else { [IO.File]::Delete($dest) }
            }
            # Keep replaced files for recovery, including locally edited README/source files.
            $backup=Safe-Path ('launcher/bin/backups/'+$id)
            [void][IO.Directory]::CreateDirectory((Join-Path $backup 'old'))
            foreach ($entry in $plan) {
                if ($entry.existed) { [IO.File]::Copy((Join-Path $work ('old/'+$entry.index)),(Join-Path $backup ('old/'+$entry.index))) }
            }
            [IO.File]::Copy($pending,(Join-Path $backup 'journal.json'))
            [IO.File]::Delete($pending)
        } catch { if(Test-Path -LiteralPath $pending){Restore-Update};throw }
    } finally {
        if (!(Test-Path -LiteralPath $pending) -and [IO.Directory]::Exists($work)) { [IO.Directory]::Delete($work,$true) }
    }
    return $m.version
}
function Apply-Package($archive,$current,$expectedVersion,$expectedManifestHash=$null) {
    return Apply-UniversalPackage $archive $current $expectedVersion $expectedManifestHash
}
function Release-Asset($release,$name) {
    $assets=@($release.assets | Where-Object name -ceq $name)
    if ($assets.Count -ne 1) { throw "Release $($release.tag_name) is missing $name." }
    $asset=$assets[0]
    $url="https://github.com/$repo/releases/download/$($release.tag_name)/$name"
    if ($asset.browser_download_url -cne $url -or $asset.digest -notmatch '^sha256:[a-f0-9]{64}$') { throw 'The official update asset or its checksum is unavailable.' }
    return $asset
}
function Download-Asset($asset) {
    $temp=[IO.Path]::GetTempFileName()
    try {
        Invoke-WebRequest -UseBasicParsing $asset.browser_download_url -OutFile $temp -TimeoutSec 180
        if (('sha256:'+(File-Hash $temp)) -cne $asset.digest) { throw 'Downloaded update failed its release checksum.' }
        return $temp
    } catch { [IO.File]::Delete($temp);throw }
}
function Online-UniversalUpdate($current,$release) {
    $latest=[string]$release.tag_name
    $metadata=Download-Asset (Release-Asset $release 'Otono-v95-Update.json')
    try {
        $manifestHash=File-Hash $metadata
        $m=Read-ReleaseManifest ([IO.File]::ReadAllText($metadata))
        if ($m.version -cne $latest) { throw 'Release metadata and tag differ.' }
        $jar=@($m.files | Where-Object path -ceq 'server/target/server.jar')[0]
        if ([version]$current.Substring(1) -gt [version]$latest.Substring(1)) { Show-Info "Otono $current is newer than the published release.";return }
        if ($current -ceq $latest -and (Matches (Safe-Path 'server/target/server.jar') $jar.sha256 $false)) { Show-Info "Otono $current is up to date.";return }
        $message=if($current -ceq $latest){"Repair the Otono $latest server build? Your saved characters, game assets and config are kept."}else{"Update Otono $current to ${latest}? Your saved characters, game assets and config are kept."}
        if (!(Confirm-Update $message)) { return }
        Require-Stopped
        Write-Host "Downloading Otono $latest..."
        $package=Download-Asset (Release-Asset $release 'Otono-v95-Update.zip')
        try {
            Write-Host 'Installing verified release files...'
            $installed=Apply-Package $package $current $latest $manifestHash
            Show-Info "Updated to $installed. Reopen Otono.cmd to play."
            return $true
        } finally { [IO.File]::Delete($package) }
    } finally { [IO.File]::Delete($metadata) }
}
function Confirm-Update([string]$message) {
    return [Windows.Forms.MessageBox]::Show($message, 'Otono updates', 'YesNo', 'Question') -eq 'Yes'
}
function Online-Update($current) {
    [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12
    $headers=@{'User-Agent'='Otono-v95-launcher';Accept='application/vnd.github+json'}
    Write-Host "Checking GitHub for updates to Otono $current..."
    $release=Invoke-RestMethod "https://api.github.com/repos/$repo/releases/latest" -Headers $headers -TimeoutSec 20
    $latest=[string]$release.tag_name
    if ($latest -notmatch '^v\d+\.\d+\.\d+$' -or $release.draft -or $release.prerelease) { throw 'GitHub did not return a stable Otono release.' }
    return Online-UniversalUpdate $current $release
}

try {
    [void](Safe-Path 'launcher/bin/update.lock')
    [void][IO.Directory]::CreateDirectory($bin)
    $lock=[IO.File]::Open((Join-Path $bin 'update.lock'),'OpenOrCreate','ReadWrite','None')
    try {
        if (Test-Path -LiteralPath $pending) { Require-Stopped;Restore-Update }
        $current=Current-Version
        if ($Package) { Apply-Package ([IO.Path]::GetFullPath($Package)) $current $null }
        elseif (Online-Update $current) { exit 10 }
    } finally { $lock.Dispose() }
} catch {
    if ($Package) { throw }
    [void][Windows.Forms.MessageBox]::Show($_.Exception.Message,'Otono update','OK','Warning')
    exit 1
}
