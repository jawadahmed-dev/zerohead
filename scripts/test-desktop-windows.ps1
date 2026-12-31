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
foreach ($helper in 'zerohead','zerohead-presence','zerohead-page','zerohead-app-update') {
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
if (Test-Path "$env:LOCALAPPDATA\zerohead-desktop\*.exe") { throw 'Programs left behind' }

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

# The last update of the Tauri app, which starts by itself while the window is closed, and the computer is
# switched off in the middle. Whenever that is, the old app is there, or the next login or setup repairs it.
$once = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\RunOnce'
$beside = "$env:LOCALAPPDATA\Programs\.zerohead-setup1"
$menu = "$env:APPDATA\Microsoft\Windows\Start Menu\Programs\zerohead.lnk"
$shell = New-Object -ComObject WScript.Shell
function Within($folder) { Get-Process | Where-Object { $_.Path -like "$folder\*" } }
function Files { (Get-ChildItem $app -File -Recurse | ForEach-Object { "$($_.FullName) $((Get-FileHash $_.FullName).Hash)" }) -join "`n" }
function Login {
    $said = (Get-ItemProperty $once -ErrorAction SilentlyContinue).'!zerohead-repair'
    if (!$said) { return }
    Start-Process cmd.exe "/d /s /c `"$said`"" -Wait -WindowStyle Hidden
    # Because of the ! Windows does this only now.
    Remove-ItemProperty $once '!zerohead-repair' -ErrorAction SilentlyContinue
}
function Arranged {
    $values = Get-ItemProperty $once -ErrorAction SilentlyContinue
    return [bool]($values.'!zerohead-repair' -or $values.'zerohead-repair')
}
Run-App "$work\old.exe" '/S'
$old = Files
function Cut($point, $reached) {
    $process = Start-Process $setup '/P /UPDATE' -PassThru
    $there = Until 180 { $process.HasExited -or (& $reached) }
    if (!$there -or $process.HasExited) { throw "Not cut short: $point" }
    taskkill /F /T /PID $process.Id | Out-Null
    $process.WaitForExit()
    if (!(Until 30 { !(Within $beside) })) { throw 'The new app still runs' }
    Write-Host "Cut short $point. The app is there: $(Test-Path $app)"
}
Cut 'while it unpacks' { Test-Path "$beside\new\runtime" }
if ((Files) -cne $old) { $problems += 'A setup that was cut short while it unpacked changed the old app' }
Cut 'while the new app is tried' { Within "$beside\new" }
if ((Files) -cne $old) { $problems += 'A setup that was cut short while it tried the new app changed the old one' }
# Something that stands in the new folder keeps it from being moved, so the setup waits between the two moves.
foreach ($repair in 'login','setup') {
    $script:holds = $null
    Cut "between the two moves, before the next $repair" {
        if (!$script:holds -and (Within "$beside\new")) { $script:holds = Start-Process ping.exe '-n 90 127.0.0.1' -WorkingDirectory "$beside\new\app" -PassThru -WindowStyle Hidden }
        !(Test-Path $app)
    }
    $holds.Kill(); $holds.WaitForExit()
    if (Test-Path $app) { throw 'Not between the two moves' }
    if ($repair -eq 'login') {
        Login
        if (!(Test-Path $app) -or (Files) -cne $old) { $problems += 'The next login does not bring the old app back' }
        if ((Test-Path $beside) -or !(Test-Path $key) -or !(Test-Path $menu)) { $problems += 'The next login leaves something behind, or takes something away' }
    } else {
        Run-App $setup '/P /UPDATE'
        Window
        if ((Test-Path $beside) -or (Test-Path "$app\zerohead.exe") -or (Arranged)) { $problems += 'The next setup leaves something behind' }
    }
}
# And when only Windows was not told yet: its menu and its list of apps are still those of before.
$link = $shell.CreateShortcut($menu); $link.WorkingDirectory = $app; $link.Save()
Set-ItemProperty $key DisplayVersion '0.0.1'
if (!(Test-Path $once)) { New-Item $once | Out-Null }
Set-ItemProperty $once '!zerohead-repair' "`"$env:LOCALAPPDATA\zerohead-desktop\zerohead-setup.exe`" --repair `"$beside`""
Login
if ($shell.CreateShortcut($menu).WorkingDirectory -eq $app -or (Get-ItemProperty $key).DisplayVersion -ne $index.version) { $problems += 'After a login Windows still knows the old app' }
Window

# An earlier helper is still fetching with the window closed. Neither setup nor removal may
# wait for an hour, disturb the installed copy or discard the download underneath that helper.
$helpers = "$env:LOCALAPPDATA\zerohead-desktop"
$held = [IO.File]::Open("$helpers\app-update.lock", 'OpenOrCreate', 'ReadWrite', 'ReadWrite')
$installed = Files
try {
    $held.Lock(0, 1)
    $busy = Ends $setup '/S' 60
    if ($busy -ne 6 -or (Test-Path $beside) -or (Files) -cne $installed) { throw "Setup while fetching: $busy" }
    $busy = Ends "$app\uninstall.exe" "/S _?=$app" 60
    if ($busy -ne 6 -or (Files) -cne $installed -or !(Test-Path $key)) { throw "Uninstall while fetching: $busy" }
} finally { $held.Dispose() }
Write-Host 'Setup and uninstall both left the busy updater alone'

# Links in the app's folder and in the place of the old app's data. What they point to is somebody else's.
$else = (New-Item -Type Directory "$work\somebody else's").FullName
Set-Content "$else\page.md" 'keep me'
New-Item -Type Junction "$app\app\linked" -Target $else | Out-Null
New-Item -Type Junction "$env:APPDATA\app.zerohead.desktop" -Target $else | Out-Null
New-Item -Type Directory "$env:LOCALAPPDATA\app.zerohead.desktop\EBWebView" -Force | Out-Null
Run-App "$app\uninstall.exe" '/S'
if ((Get-Content "$else\page.md" -ErrorAction SilentlyContinue) -ne 'keep me') { $problems += 'The uninstaller deleted what a link points to' }
foreach ($path in $app,"$env:LOCALAPPDATA\app.zerohead.desktop","$env:APPDATA\app.zerohead.desktop") { if (Test-Path $path) { $problems += "Left behind: $path" } }
if ((State) -cne $before) { throw 'Changed the data' }

# A virus scanner took the updater out of the new app. The check that decides whether an update stays must see it.
Run-App $setup '/S'
Move-Item "$app\app\resources\zerohead-page.exe" "$work\page.exe"
if ((Ends "$app\zerohead-desktop.exe" '--check --offscreen' 120) -eq 0) { $problems += 'An app without its page helper passes the check' }
Move-Item "$work\page.exe" "$app\app\resources\zerohead-page.exe"
Remove-Item "$app\app\resources\zerohead-app-update.exe"
if ((Ends "$app\zerohead-desktop.exe" '--check --offscreen' 120) -eq 0) { $problems += 'An app without its updater passes the check, and would never be updated again' }
Remove-Item "$env:ZEROHEAD_APP_HOME\ready" -ErrorAction SilentlyContinue

# An update was cut short while it was tried, and the person removes the app before the next login.
Run-App $setup '/S'
$left = "$env:LOCALAPPDATA\Programs\.zerohead-abc123"
$helper = "$work\zerohead-desktop\helper.exe"
New-Item -Type Directory "$left\previous","$work\zerohead-desktop" | Out-Null
Copy-Item "$app\app\resources\zerohead-app-update.exe" $helper
Copy-Item "$app\zerohead-desktop.exe" "$left\previous"
[IO.File]::WriteAllText("$left\zerohead-staging-v1", $app)
if (!(Test-Path $once)) { New-Item $once | Out-Null }
# One name is of today, and the other of a version before.
foreach ($name in '!zerohead-repair','zerohead-repair') { Set-ItemProperty $once $name "`"$helper`" --repair `"$left`"" }
Set-Content "$helpers\app-update.mine" 'keep me'
Set-Content "$helpers\my-zerohead-app-update.exe" 'keep me'
Run-App "$app\uninstall.exe" '/S'
if (Test-Path $app) { throw 'Removal failed' }
if (Test-Path $left) { $problems += 'Removal left an update behind' }
foreach ($name in 'app-update.mine','my-zerohead-app-update.exe') {
    if ((Get-Content "$helpers\$name" -ErrorAction SilentlyContinue) -ne 'keep me') { $problems += "Removed another file: $name" }
    Remove-Item "$helpers\$name" -ErrorAction SilentlyContinue
}
if (Arranged) { $repaired = Ends $helper "--repair `"$left`"" 60 }
if (Test-Path $app) { $problems += "The login repair brings back an app that was removed ($repaired)" }
foreach ($name in '!zerohead-repair','zerohead-repair') { Remove-ItemProperty $once $name -ErrorAction SilentlyContinue }
Remove-Item $left,$app -Recurse -Force -ErrorAction SilentlyContinue

# The setup has no first page, and it unpacks for a while. Somebody who sees nothing yet starts it once more.
function Both($first, $second) {
    foreach ($one in $first, $second) { if ($one -and !$one.WaitForExit(300000)) { taskkill /F /T /PID $one.Id | Out-Null; $script:problems += 'A setup that never ends' } }
}
$first = Start-Process $setup '/S' -PassThru
$null = $first.Handle
$there = Until 120 { Test-Path "$beside\new\app" }
$second = Start-Process $setup '/S' -PassThru
$null = $second.Handle
Both $first $second
Write-Host "Two setups at once, the first one unpacks: $there. They ended with $($first.ExitCode) and $($second.ExitCode). The app is there: $(Test-Path $app)"
if (!(Test-Path "$app\zerohead-desktop.exe")) { $problems += 'The setup was started twice, and neither of the two puts the app there' }
if ($there -and ($first.ExitCode -ne 0 -or $second.ExitCode -ne 5)) { $problems += 'The second setup does not leave it to the first one' }

# Somebody opens the app while the setup unpacks beside it. This is what the app does at each start.
Run-App $setup '/S'
$first = Start-Process $setup '/S' -PassThru
$null = $first.Handle
$there = Until 120 { Test-Path "$beside\new\app" }
Start-Process "$app\app\resources\zerohead-app-update.exe" "--clean `"$app`"" -WorkingDirectory "$env:LOCALAPPDATA\zerohead-desktop" -Wait -WindowStyle Hidden
Both $first $null
Write-Host "The app was opened while the setup unpacked: $there. The setup ended with $($first.ExitCode)"
if ($first.ExitCode -ne 0) { $problems += 'The app that is opened takes away what the setup unpacks' }
Window

# The app's own question when somebody uninstalls. Esc is "Keep it". "Remove" has to be pressed itself
# (`OnlyByPressing`), with the keys of `theKeysOfTheInstallersTestRemoveIt`. Ctrl+Enter is "Finish" after that.
Add-Type -AssemblyName System.Windows.Forms
$asked = $false
function Answer($keys, $programs, $reads = 2) {
    $script:asked = $false
    $script:pause = $reads
    Start-Process "$app\uninstall.exe"
    $answered = Until 180 {
        $open = @(Get-Process zerohead-desktop -ErrorAction SilentlyContinue)
        $window = $open | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
        if ($window -and $open.Count -ge $programs) { $script:asked = $true }
        if ($window -and $asked) {
            # The question comes over the app that is open, and its button works only after a look at the companies.
            Start-Sleep -Seconds $pause
            $script:pause = 2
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
$process = Start-Process "$app\zerohead-desktop.exe" '--remove' -PassThru
$null = $process.Handle
$answered = Until 120 {
    $window = Get-Process zerohead-desktop -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
    if ($window) { Start-Sleep -Seconds 2; try { if ($shell.AppActivate($window.Id)) { [System.Windows.Forms.SendKeys]::SendWait('{ESC}') } } catch { Write-Host "No keys: $_" } }
    $process.HasExited
}
Write-Host "Keep it, asked without the uninstaller: $answered, exit code $(if ($answered) { $process.ExitCode })"
if (!$answered) { Get-Process zerohead-desktop | Stop-Process -Force }
$kept = Answer '{ESC}' 1
Write-Host "Keep it: the app is $kept"
if ($kept -eq 'gone') { $problems += 'The person said Keep it, and the app was taken away all the same' }
# The usual case: the app is in the tray, so the open one asks. The launcher and the app are two programs.
Run-App $setup '/S'
Start-Process "$app\zerohead-desktop.exe"
$there = Until 90 { Get-Process zerohead-desktop -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } }
$removed = Answer '+{TAB}{ENTER}{ENTER}+{TAB}{ENTER}^{ENTER}' 3 20
Write-Host "The app was open: $there. Remove: the app is $removed"
if ($removed -ne 'gone') { $problems += "The person said Remove while the app was open, and the app is not gone ($removed)" }

# A browser that was opened from the app stands in the folder the app stands in, and keeps it from being moved.
Run-App $setup '/S'
$folder = $shell.CreateShortcut($menu).WorkingDirectory
Write-Host "The app starts in: $folder"
if ($folder) {
    $browser = Start-Process ping.exe '-n 90 127.0.0.1' -WorkingDirectory $folder -PassThru -WindowStyle Hidden
    try { Rename-Item $app 'moved'; Rename-Item "$env:LOCALAPPDATA\Programs\moved" 'zerohead-desktop' }
    catch { $problems += 'No update can be put in place while a program is open that was started from the app' }
    $browser.Kill(); $browser.WaitForExit()
}

# The app does not start any more. Windows Settings, Apps, Uninstall is what is left to the person, who is
# asked, and the answer is Yes.
Run-App $setup '/S'
Copy-Item "$env:SystemRoot\System32\where.exe" "$app\zerohead-desktop.exe" -Force
# When zerohead cannot be stopped either, the app has to stay: its agents would go on with nobody to see them.
$server = "$app\app\resources\zerohead.exe"
Copy-Item $server "$work\server.exe"
Copy-Item "$env:SystemRoot\System32\where.exe" $server -Force
Start-Process "$app\uninstall.exe"
$gone = Until 20 {
    try { if ($shell.AppActivate('zerohead Uninstall')) { [System.Windows.Forms.SendKeys]::SendWait('{ENTER}') } } catch { Write-Host "No keys: $_" }
    Start-Sleep -Milliseconds 500
    !(Test-Path "$app\uninstall.exe")
}
if ($gone -or !(Test-Path "$app\app")) { $problems += 'The app was removed though zerohead could not be stopped' }
Get-Process | Where-Object { $_.Path -like "$env:TEMP\~nsu*" } | Stop-Process -Force
Copy-Item "$work\server.exe" $server -Force
Start-Process "$app\uninstall.exe"
$removed = Until 60 {
    try { if ($shell.AppActivate('zerohead Uninstall')) { [System.Windows.Forms.SendKeys]::SendWait('y') } } catch { Write-Host "No keys: $_" }
    Start-Sleep -Milliseconds 500
    !(Test-Path "$app\uninstall.exe")
}
if (!$removed) { $problems += 'An app that does not start cannot be removed' }
if ((State) -cne $before) { throw 'Changed the data' }
Get-Process | Where-Object { $_.Path -like "$env:TEMP\~nsu*" } | Stop-Process -Force
Remove-Item $app,$key -Recurse -Force -ErrorAction SilentlyContinue

if ($problems) { throw ($problems -join '. ') }
