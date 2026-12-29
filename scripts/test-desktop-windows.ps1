param([string]$Release)
$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true') { throw 'Only on a fresh runner' }
$app = "$env:LOCALAPPDATA\Programs\zerohead-desktop"
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead'
$data = "$env:LOCALAPPDATA\zerohead"
foreach ($path in $app,$key,$data,"$env:LOCALAPPDATA\Programs\zerohead") {
    if (Test-Path $path) { throw "Already present: $path" }
}
$work = (New-Item -Type Directory "$env:TEMP\desktop-test-$PID").FullName
$env:ZEROHEAD_SERVICE_NAME = "zerohead-test-$PID"
$env:ZEROHEAD_INSTALL_DIR = "$work\program"
$env:ZEROHEAD_HOME = "$work\home"
$env:ZEROHEAD_APP_HOME = "$work\preferences"
$index = Get-Content -Raw "$Release\latest\desktop-windows-x86_64" | ConvertFrom-StringData
$setup = (Resolve-Path "$Release\releases\$($index.version)\$($index.file)").Path
function Run-App($program, $arguments) {
    $process = Start-Process $program -ArgumentList $arguments -PassThru -Wait
    if ($process.ExitCode -ne 0) { throw "$program failed: $($process.ExitCode)" }
}
function State {
    (Get-ChildItem $data -Force -Recurse | Sort-Object FullName | ForEach-Object {
        "$($_.FullName) $($_.LastWriteTimeUtc.Ticks) $((Get-FileHash $_.FullName).Hash)"
    }) -join "`n"
}
function Window {
    # With this Java does not start when the archive of classes does not fit the files that were installed.
    $env:JAVA_TOOL_OPTIONS = '-Xshare:on'
    Run-App "$app\zerohead-desktop.exe" '--check'
    $env:JAVA_TOOL_OPTIONS = $null
    if ((Get-Content -Raw "$env:ZEROHEAD_APP_HOME\ready") -ne $index.version) { throw 'Wrong app' }
    Remove-Item "$env:ZEROHEAD_APP_HOME\ready"
    if ((State) -cne $before) { throw 'Changed the data' }
}
New-Item -Type Directory $data | Out-Null
Set-Content "$data\instance.sqlite" 'keep me'
$before = State
Invoke-WebRequest 'https://zerohead.app/download/releases/0.41.0/zerohead-desktop-0.41.0-windows-x86_64-setup.exe' -OutFile "$work\old.exe"
if ((Get-FileHash "$work\old.exe").Hash -ne 'd7b6ae6d924b38b32574b6ba6eb83a2b4c491cd51d95b772ca9f629c8c1eb747') { throw 'Wrong old installer' }
Run-App "$work\old.exe" '/S'
if (!(Test-Path "$app\zerohead.exe")) { throw 'Old app not installed' }
Set-ItemProperty $key InstallLocation $data
Run-App $setup "/P /UPDATE /D=$data"
if ((Test-Path "$app\zerohead.exe") -or (Get-ItemProperty $key).DisplayVersion -ne $index.version) { throw 'Upgrade failed' }
foreach ($helper in 'zerohead','zerohead-presence','zerohead-app-update') {
    if (!(Test-Path "$app\app\resources\$helper.exe")) { throw "Missing $helper" }
}
Window
$env:TEST_DESKTOP_APP = $app
$env:TEST_DESKTOP_UPDATE = $setup
cargo test --locked -p zerohead-update --test desktop -- --include-ignored --nocapture
if ($LASTEXITCODE) { throw 'App update failed' }
Window
Run-App "$app\uninstall.exe" '/S'
if ((Test-Path $key) -or (Test-Path $app) -or (State) -cne $before) { throw 'Removal failed' }
