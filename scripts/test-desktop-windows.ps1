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
    Run-App "$app\zerohead-desktop.exe" '--check'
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

# What a person is left with when something goes wrong. All of them are tried, and the run fails at the end.
$problems = @()
function Ends($program, $arguments, $seconds) {
    # A launcher that finds no Java waits behind a message, so nothing here waits for ever.
    $process = Start-Process $program -ArgumentList $arguments -PassThru
    if (!$process.WaitForExit($seconds * 1000)) { taskkill /F /T /PID $process.Id | Out-Null; return 'never' }
    return $process.ExitCode
}
function Until($seconds, $test) {
    $end = (Get-Date).AddSeconds($seconds)
    while ((Get-Date) -lt $end) { if (& $test) { return $true }; Start-Sleep -Milliseconds 50 }
    return $false
}

# A virus scanner took the updater out of the new app. The check that decides whether an update stays must see it.
Run-App $setup '/S'
Remove-Item "$app\app\resources\zerohead-app-update.exe"
if ((Ends "$app\zerohead-desktop.exe" '--check --offscreen' 120) -eq 0) { $problems += 'An app without its updater passes the check, and would never be updated again' }
Remove-Item "$env:ZEROHEAD_APP_HOME\ready" -ErrorAction SilentlyContinue

# An update was cut short while it was tried, and the person removes the app before the next login.
Run-App $setup '/S'
$once = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce'
$left = "$env:LOCALAPPDATA\Programs\.zerohead-abc123"
$helper = "$work\zerohead-desktop\helper.exe"
New-Item -Type Directory "$left\previous","$work\zerohead-desktop" | Out-Null
Copy-Item "$app\app\resources\zerohead-app-update.exe" $helper
Copy-Item "$app\zerohead-desktop.exe" "$left\previous"
[IO.File]::WriteAllText("$left\zerohead-staging-v1", $app)
if (!(Test-Path $once)) { New-Item $once | Out-Null }
Set-ItemProperty $once 'zerohead-repair' "`"$helper`" --repair `"$left`""
Run-App "$app\uninstall.exe" '/S'
if (Test-Path $app) { throw 'Removal failed' }
if ((Get-ItemProperty $once).'zerohead-repair') { $repaired = Ends $helper "--repair `"$left`"" 60 }
if (Test-Path $app) { $problems += "The login repair brings back an app that was removed ($repaired)" }
Remove-ItemProperty $once 'zerohead-repair' -ErrorAction SilentlyContinue
Remove-Item $left,$app -Recurse -Force -ErrorAction SilentlyContinue

# The app's own question when somebody uninstalls. Esc is "Keep it", Ctrl+Enter is "Remove" and then "Close".
Add-Type -AssemblyName System.Windows.Forms
$shell = New-Object -ComObject WScript.Shell
$asked = $false
function Answer($keys, $programs) {
    $script:asked = $false
    Start-Process "$app\uninstall.exe"
    $answered = Until 180 {
        $open = @(Get-Process zerohead-desktop -ErrorAction SilentlyContinue)
        $window = $open | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
        if ($window -and $open.Count -ge $programs) { $script:asked = $true }
        if ($window -and $asked) {
            Start-Sleep -Seconds 2
            try { if ($shell.AppActivate($window.Id)) { [System.Windows.Forms.SendKeys]::SendWait($keys) } } catch { Write-Host "No keys: $_" }
        }
        $asked -and !$open.Count
    }
    Write-Host "Asked: $asked. Answered with ${keys}: $answered"
    $gone = $answered -and (Until 30 { !(Test-Path "$app\zerohead-desktop.exe") })
    $over = @(Get-Process | Where-Object { $_.Name -eq 'zerohead-desktop' -or $_.Path -like "$env:TEMP\~nsu*" })
    if ($over) { $over | Stop-Process -Force -ErrorAction SilentlyContinue; $over | Wait-Process -Timeout 30 -ErrorAction SilentlyContinue }
    if (!$answered) { return 'no answer' } elseif ($gone) { return 'gone' } else { return 'there' }
}
Run-App $setup '/S'
$kept = Answer '{ESC}' 1
Write-Host "Keep it: the app is $kept"
if ($kept -eq 'gone') { $problems += 'The person said Keep it, and the app was taken away all the same' }
# The usual case: the app is in the tray, so the open one asks. The launcher and the app are two programs.
Run-App $setup '/S'
Start-Process "$app\zerohead-desktop.exe"
$there = Until 90 { Get-Process zerohead-desktop -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } }
$removed = Answer '^{ENTER}' 3
Write-Host "The app was open: $there. Remove: the app is $removed"
if ($removed -eq 'there') { $problems += 'The person said Remove while the app was open, and the app stays' }

# A browser that was opened from the app stands in the folder the app stands in, and keeps it from being moved.
Run-App $setup '/S'
$folder = $shell.CreateShortcut("$env:APPDATA\Microsoft\Windows\Start Menu\Programs\zerohead.lnk").WorkingDirectory
Write-Host "The app starts in: $folder"
if ($folder) {
    $browser = Start-Process ping.exe '-n 90 127.0.0.1' -WorkingDirectory $folder -PassThru -WindowStyle Hidden
    try { Rename-Item $app 'moved'; Rename-Item "$env:LOCALAPPDATA\Programs\moved" 'zerohead-desktop' }
    catch { $problems += 'No update can be put in place while a program is open that was started from the app' }
    $browser.Kill(); $browser.WaitForExit()
}

# The app does not start any more. Windows Settings, Apps, Uninstall is what is left to the person.
Run-App $setup '/S'
Copy-Item "$env:SystemRoot\System32\where.exe" "$app\zerohead-desktop.exe" -Force
Start-Process "$app\uninstall.exe"
if (!(Until 60 { !(Test-Path "$app\uninstall.exe") })) { $problems += 'An app that does not start cannot be removed' }
Get-Process | Where-Object { $_.Path -like "$env:TEMP\~nsu*" } | Stop-Process -Force
Remove-Item $app,$key -Recurse -Force -ErrorAction SilentlyContinue

# The last update of the Tauri app, which starts by itself while the window is closed, and the computer is switched off.
Run-App "$work\old.exe" '/S'
$process = Start-Process $setup '/P /UPDATE' -PassThru
if (!(Until 120 { $process.HasExited -or !(Test-Path "$app\zerohead.exe") })) { throw 'The new setup did nothing' }
if ($process.HasExited) { throw 'Too quick to cut short' }
$process.Kill(); $process.WaitForExit()
Remove-Item "$env:ZEROHEAD_APP_HOME\ready" -ErrorAction SilentlyContinue
if (!(Test-Path "$app\zerohead.exe") -and (!(Test-Path "$app\zerohead-desktop.exe") -or (Ends "$app\zerohead-desktop.exe" '--check --offscreen' 120) -ne 0)) {
    $problems += 'A setup that was cut short leaves neither the old app nor the new one'
}
if ($problems) { throw ($problems -join '. ') }
