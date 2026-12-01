param([string]$ConfigPath = (Join-Path (Split-Path -Parent $PSScriptRoot) 'config.yaml'))
$ErrorActionPreference = 'Stop'
# Preserve the player's file, including comments, encoding and existing multiplier values.
if (![IO.File]::Exists($ConfigPath)) { return }
$reader = New-Object IO.StreamReader($ConfigPath, (New-Object Text.UTF8Encoding($false)), $true)
try { $text = $reader.ReadToEnd(); $encoding = $reader.CurrentEncoding } finally { $reader.Dispose() }
$newline = if ($text.Contains("`r`n")) { "`r`n" } else { "`n" }
$defaults = [ordered]@{
    QUEST_EXP_RATE = '1  # Quest and tutorial reward EXP. Independent of EXP_RATE.'
    PQ_EXP_RATE = '1     # PQ stage/completion reward EXP. Monster kills use EXP_RATE.'
}
$lines = @()
foreach ($key in $defaults.Keys) {
    $escaped = [regex]::Escape($key)
    $pattern = '(?m)^[ \t]*(?:' + $escaped + '|"' + $escaped + '"|' + "'" + $escaped + "'" + ')[ \t]*:'
    if (![regex]::IsMatch($text, $pattern)) { $lines += $key + ': ' + $defaults[$key] }
}
if ($lines.Count -gt 0) {
    $addition = $newline + '# Additional EXP settings (1 = original rewards)' + $newline + ($lines -join $newline) + $newline
    [IO.File]::AppendAllText($ConfigPath, $addition, $encoding)
}
