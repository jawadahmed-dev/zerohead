$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true') { throw 'For a GitHub runner only.' }
function Registry {
    $keys = @('Microsoft\Windows\CurrentVersion\Run','Microsoft\Windows\CurrentVersion\Uninstall\zerohead',
              'Classes\zerohead','Classes\zerohead-trial','Classes\app.zerohead.desktop','Classes\app.zerohead.trial')
    foreach ($key in $keys) {
        if (Test-Path "HKCU:\Software\$key") { reg query "HKCU\Software\$key" /s }
    }
}
$before = (Registry) -join "`n"
$marker = [Guid]::NewGuid().ToString('N')
$root = Join-Path $env:LOCALAPPDATA "zerohead-trial-$($marker.Substring(0,8))"
$parameters = @($marker, (Resolve-Path 'packed/windows.zip').Path, '/trial/zerohead', '/trial/data', 'Trial-Ubuntu')
try {
    # A moved archive with a bad timestamp silently falls back to the slow path by default.
    $env:JAVA_TOOL_OPTIONS = '-Xshare:on -Xlog:cds=info,class+path=info:file=trial-shared.log'
    & "$PSScriptRoot/windows.ps1" start @parameters
    if ((& "$PSScriptRoot/windows.ps1" status @parameters) -ne 'running') { throw 'No trial window' }
    if (!(Test-Path "$root/choices/zerohead-trial/window.pid")) { throw 'Wrong folder' }
    foreach ($name in 'zerohead', 'zerohead-presence', 'zerohead-app-update') {
        if (!(Test-Path "$root/zerohead trial/app/resources/$name.exe")) { throw "Missing $name" }
    }
    if (!(Test-Path "$root/zerohead trial/app/start.jsa")) { throw 'Missing startup archive' }
    'The packed window opened in its own folder with all three helpers.'
    & "$PSScriptRoot/windows.ps1" stop @parameters
    if ((& "$PSScriptRoot/windows.ps1" status @parameters) -ne 'stopped') { throw 'Still open' }
    & "$PSScriptRoot/windows.ps1" start @parameters
    if ((& "$PSScriptRoot/windows.ps1" status @parameters) -ne 'running') { throw 'Could not open a second time' }
    'The same app opened a second time with the startup archive required.'
} catch {
    Write-Host $_.Exception.Message $_.ScriptStackTrace
    if (Test-Path "$root/trial-shared.log") { Get-Content "$root/trial-shared.log" -Tail 25 | Where-Object { $_.Length -lt 512 } }
    throw
} finally {
    & "$PSScriptRoot/windows.ps1" stop @parameters
    & "$PSScriptRoot/windows.ps1" remove @parameters
}
if (Test-Path $root) { throw 'Trial left behind' }
if (((Registry) -join "`n") -cne $before) { throw 'Login, link or uninstall entries changed' }
'The window closed, the folder is gone and the registry entries are unchanged.'
