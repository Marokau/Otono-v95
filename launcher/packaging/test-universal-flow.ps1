param([string]$First,[string]$Future,[string]$Bad)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'update-functions.ps1')
$script:accept=$true;$script:prompts=New-Object Collections.ArrayList
$script:downloads=0;$script:info=''
function Confirm-Update([string]$message){[void]$script:prompts.Add($message);return $script:accept}
function Show-Info($message){$script:info=$message}
function Set-TestRelease($directory,$version){
    $script:payloadDirectory=$directory;$assets=@()
    foreach($name in @('Otono-v95-Update.json','Otono-v95-Update.zip')){
        $assets+=@{name=$name;browser_download_url="https://github.com/Marokau/Otono-v95/releases/download/$version/$name";digest=('sha256:'+(File-Hash (Join-Path $directory $name)))}
    }
    $script:release=@{tag_name=$version;draft=$false;prerelease=$false;assets=$assets}
}
function Invoke-RestMethod {param($Uri,$Headers,$TimeoutSec);return $script:release}
function Invoke-WebRequest {
    param([Parameter(Position=0)][string]$Uri,[switch]$UseBasicParsing,[string]$OutFile,[int]$TimeoutSec)
    $name=[IO.Path]::GetFileName(([uri]$Uri).AbsolutePath)
    if($name -eq 'Otono-v95-Update.zip'){$script:downloads++}
    [IO.File]::Copy((Join-Path $script:payloadDirectory $name),$OutFile,$true)
}
Set-TestRelease $First 'v0.3.1'
if(!(Online-Update (Current-Version)) -or (Current-Version) -ne 'v0.3.1'){throw 'Transition failed'}
if(!$script:prompts[0].Contains('v0.3.0 to v0.3.1?')){throw 'Transition confirmation is wrong'}
$source=[IO.File]::ReadAllText((Join-Path $PSScriptRoot 'Update-Otono.ps1'))
$prefix=$source.Substring(0,$source.LastIndexOf("`ntry {"))
[IO.File]::WriteAllText((Join-Path $PSScriptRoot 'installed-functions.ps1'),$prefix)
. (Join-Path $PSScriptRoot 'installed-functions.ps1')
function Confirm-Update([string]$message){[void]$script:prompts.Add($message);return $script:accept}
function Show-Info($message){$script:info=$message}
Set-TestRelease $Future 'v0.3.2'
$script:accept=$false;$count=$script:downloads
[void](Online-Update (Current-Version))
if((Current-Version) -ne 'v0.3.1' -or $script:downloads -ne $count){throw 'Declined update changed installation'}
$script:accept=$true
if(!(Online-Update (Current-Version)) -or (Current-Version) -ne 'v0.3.2'){throw 'Future one-button update failed'}
$count=$script:prompts.Count
[void](Online-Update (Current-Version))
if($script:prompts.Count -ne $count -or $script:info -notmatch 'up to date'){throw 'Healthy install was not recognized'}
[IO.File]::WriteAllText((Join-Path $root 'server/target/server.jar'),'stale jar with current marker')
if(!(Online-Update (Current-Version)) -or !$script:prompts[$script:prompts.Count-1].StartsWith('Repair')){throw 'Stale build was not repaired'}
Set-TestRelease $Bad 'v0.3.3'
try{[void](Online-Update (Current-Version));throw 'Unsafe manifest was accepted'}catch{if($_.Exception.Message -notmatch 'Unmanaged update path'){throw}}
if((Current-Version) -ne 'v0.3.2'){throw 'Rejected package advanced marker'}
Write-Output 'PASS: transition, future upgrade, cancel, up-to-date, stale-JAR repair and protected-path rejection.'
