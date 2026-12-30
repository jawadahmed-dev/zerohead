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
$root = Join-Path $env:LOCALAPPDATA "zerohead-trial-$marker"
$parameters = @($marker, (Resolve-Path 'packed/windows.zip').Path, '/trial/zerohead', '/trial/data', 'Trial-Ubuntu')
try {
    & "$PSScriptRoot/windows.ps1" start @parameters
    if ((& "$PSScriptRoot/windows.ps1" status @parameters) -ne 'running') { throw 'No trial window' }
    if (!(Test-Path "$root/choices/zerohead-trial/window.pid")) { throw 'Wrong folder' }
    foreach ($name in 'zerohead', 'zerohead-presence', 'zerohead-app-update') {
        if (!(Test-Path "$root/zerohead trial/app/resources/$name.exe")) { throw "Missing $name" }
    }
    if (!(Test-Path "$root/zerohead trial/app/start.jsa")) { throw 'Missing startup archive' }
    'The packed window opened in its own folder with all three helpers.'
} finally {
    & "$PSScriptRoot/windows.ps1" stop @parameters
    & "$PSScriptRoot/windows.ps1" remove @parameters
}
if (Test-Path $root) { throw 'Trial left behind' }
if (((Registry) -join "`n") -cne $before) { throw 'Login, link or uninstall entries changed' }
'The window closed, the folder is gone and the registry entries are unchanged.'
