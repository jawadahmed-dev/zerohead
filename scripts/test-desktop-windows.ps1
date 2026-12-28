# Runs the setup program of the desktop app (made by scripts/desktop-windows.sh) end to end on Windows.
#
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\test-desktop-windows.ps1 -Release <out folder>
#
# What it proves, above all: zerohead's data folder (%LOCALAPPDATA%\zerohead) is the same, byte for byte,
# after an install, an install told with /D= to go there, an upgrade whose registry names it, an uninstall
# as part of an upgrade, a refused one and a real one. Also: no administrator question is built in, the
# app is in %LOCALAPPDATA%\Programs\zerohead-desktop and nowhere else, it starts, and uninstalling runs
# `zerohead.exe service uninstall --from-app --json` of the app's folder before its files go, but not
# in an upgrade.
#
# For those checks the carried zerohead.exe is swapped, after the install, for a stand-in that notes how
# it was called. A second round starts the app itself. It sets up a real service under a test name and signs itself
# in (scripts/test-desktop-signed-in.mjs asks the server), and that service an
# upgrade and an upgrade's uninstaller leave running as the same process, and a real uninstall removes
# with its scheduled task, its program and its PATH entry, and keeps its data.
#
# The setup program goes by the real folders of the user, so this refuses to run where zerohead or its app
# is: it is for GitHub's runners. The app gets a test service name (zerohead-desktoptest-<pid>), a free
# port (never 4747) and folders of its own. Needs Windows PowerShell 5.1 (it compiles the stand-in)
# and Node 22 or newer.
param(
  [Parameter(Mandatory = $true)][string]$Release,
  [string]$Screens = ''
)
Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -ne 5) { throw 'run this in Windows PowerShell 5.1 (powershell.exe)' }

$data = Join-Path $env:LOCALAPPDATA 'zerohead'
$app = Join-Path $env:LOCALAPPDATA 'Programs\zerohead-desktop'
$own = Join-Path $env:LOCALAPPDATA 'app.zerohead.desktop'
$uninstallKey = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead'
$ownKey = 'HKCU:\Software\zerohead\zerohead'
# The app's plugin writes the second one when it runs as an administrator, as on GitHub's runner.
$runKeys = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run', 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Run'
function Get-LoginEntry { @($runKeys | Where-Object { Get-ItemProperty $_ -Name zerohead -ErrorAction SilentlyContinue }) }
$links = @((Join-Path ([Environment]::GetFolderPath('Programs')) 'zerohead.lnk'), (Join-Path ([Environment]::GetFolderPath('Desktop')) 'zerohead.lnk'))
foreach ($there in @($data, $app, $own, $uninstallKey, $ownKey) + $links) {
  if (Test-Path -LiteralPath $there) { throw "$there is on this computer: this test would touch it" }
}

$Release = (Resolve-Path -LiteralPath $Release).Path
$latest = @{}
foreach ($line in Get-Content -LiteralPath (Join-Path $Release 'latest\desktop-windows-x86_64')) {
  $name, $value = $line -split '=', 2
  $latest[$name] = $value
}
$version = $latest['version']
$setup = Join-Path $Release "releases\$version\$($latest['file'])"
$tmp = Join-Path ([IO.Path]::GetTempPath()) "zerohead-desktoptest-$PID"
$service = "zerohead-desktoptest-$PID"
$script:failures = 0

function Check([string]$Text, [bool]$Ok) {
  if ($Ok) { Write-Host "PASS $Text" } else { Write-Host "FAIL $Text"; $script:failures++ }
}
# Runs a program and gives its exit code. Its words are Tauri's and NSIS' own, so they are one string,
# as NSIS wants /D= and _?= last and without quotes.
function Run([string]$Program, [string]$Arguments) {
  $p = Start-Process -FilePath $Program -ArgumentList $Arguments -PassThru
  $null = $p.Handle
  if (-not $p.WaitForExit(180000)) { $p.Kill(); throw "$Program $Arguments did not end" }
  return $p.ExitCode
}
function Get-State {
  $lines = foreach ($item in Get-ChildItem -LiteralPath $data -Recurse -Force | Sort-Object FullName) {
    # Asked of the item itself: a listing gives the time its parent has noted, which can lag behind.
    $time = [IO.File]::GetLastWriteTimeUtc($item.FullName).Ticks
    if ($item.PSIsContainer) { "$($item.FullName) folder $time" }
    else { "$($item.FullName) $($item.Length) $time $((Get-FileHash -LiteralPath $item.FullName).Hash)" }
  }
  return ($lines -join "`n")
}
function Test-Data([string]$After) {
  $now = Get-State
  Check "the data folder is untouched after $After" ($now -ceq $script:before)
  if ($now -cne $script:before) {
    Compare-Object ($script:before -split "`n") ($now -split "`n") | ForEach-Object { Write-Host "  | $($_.SideIndicator) $($_.InputObject)" }
  }
}
function Test-Installed([string]$After) {
  $files = @(Get-ChildItem -LiteralPath $app -Recurse -Force | Where-Object { -not $_.PSIsContainer } | ForEach-Object { $_.FullName.Substring($app.Length + 1) } | Sort-Object)
  Check "the app is in Programs\zerohead-desktop after $After ($($files -join ', '))" (-not (Compare-Object $files @('uninstall.exe', 'zerohead-desktop.exe', 'zerohead.exe')))
  $said = (& (Join-Path $app 'zerohead.exe') --version | Out-String).Trim()
  Check "it carries zerohead $version" ($said -ceq "zerohead $version")
}
# Uninstalls as Windows does: the program copies itself to a temporary folder and goes on there.
function Uninstall {
  $null = Run (Join-Path $app 'uninstall.exe') '/S'
  for ($i = 0; $i -lt 120 -and ((Test-Path -LiteralPath $app) -or (Test-Path $uninstallKey) -or (Test-Path -LiteralPath $own)); $i++) { Start-Sleep -Milliseconds 500 }
  # The registry and the shortcuts go after the files.
  Start-Sleep -Seconds 2
}
function Test-Gone {
  Check 'the app folder is gone' (-not (Test-Path -LiteralPath $app))
  Check 'its entry in Settings and its other keys are gone' (-not (Test-Path $uninstallKey) -and -not (Test-Path 'HKCU:\Software\zerohead'))
  Check 'its shortcuts are gone' (-not ($links | Where-Object { Test-Path -LiteralPath $_ }))
  Check "the app's own folder is gone" (-not (Test-Path -LiteralPath $own))
}

$installed = Join-Path $tmp 'bin\zerohead.exe'
$script:serverPid = 0
$userPath = $null
function Get-TestTask { Get-ScheduledTask -TaskPath '\zerohead\' -TaskName $service -ErrorAction SilentlyContinue }
function Get-ListenerPid {
  $c = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
  if ($c) { return [int]$c.OwningProcess } else { return 0 }
}
function Get-UserPath {
  $key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment')
  try { return [string]$key.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames) } finally { $key.Close() }
}
# Starts the installed app and waits for its window with a web view in it.
function Start-App {
  $script:appProcess = Start-Process -FilePath (Join-Path $app 'zerohead-desktop.exe') -PassThru
  $null = $script:appProcess.Handle
  $page = $false
  for ($i = 0; $i -lt 60 -and -not $page -and -not $script:appProcess.HasExited; $i++) {
    Start-Sleep -Seconds 1
    $script:appProcess.Refresh()
    $page = $script:appProcess.MainWindowTitle -eq 'zerohead' -and @(Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe' AND ParentProcessId=$($script:appProcess.Id)").Count -gt 0
  }
  Check 'the app opens its window and its page' $page
}
# The app sets everything up by itself, and the server knows it as one device.
function Test-SignedIn {
  node (Join-Path $PSScriptRoot 'test-desktop-signed-in.mjs') $own $port | Out-Host
  if ($LASTEXITCODE -ne 0) { $script:failures++ }
  Start-Sleep -Seconds 5
  $script:appProcess.Refresh()
  Check 'the app is still open, at its window' (-not $script:appProcess.HasExited -and $script:appProcess.MainWindowTitle -eq 'zerohead')
}
function Save-Screen([string]$Name) {
  if (-not $Screens) { return }
  New-Item -ItemType Directory -Force -Path $Screens | Out-Null
  Add-Type -AssemblyName System.Drawing, System.Windows.Forms
  $size = [Windows.Forms.Screen]::PrimaryScreen.Bounds
  $picture = New-Object Drawing.Bitmap $size.Width, $size.Height
  [Drawing.Graphics]::FromImage($picture).CopyFromScreen(0, 0, 0, 0, $picture.Size)
  $picture.Save((Join-Path (Resolve-Path $Screens) "$Name.png"))
}
function Test-Service([string]$After) {
  $answers = try { (Invoke-RestMethod -TimeoutSec 5 "http://127.0.0.1:$port/api/health").version } catch { '' }
  $now = Get-ListenerPid
  Check "the service runs on, untouched, after $After (process $now)" ($answers -eq $version -and $now -ne 0 -and $now -eq $script:serverPid -and (Test-Path -LiteralPath $installed))
}

New-Item -ItemType Directory -Path $tmp | Out-Null
$script:appProcess = $null
try {
  $env:ZEROHEAD_SERVICE_NAME = $service
  $env:ZEROHEAD_SERVICE_RUNTIME = '1'
  $env:ZEROHEAD_HOME = Join-Path $tmp 'home'
  $env:ZEROHEAD_INSTALL_DIR = Join-Path $tmp 'bin'
  $listener = New-Object Net.Sockets.TcpListener ([Net.IPAddress]::Loopback, 0)
  $listener.Start()
  $port = $listener.LocalEndpoint.Port
  $listener.Stop()
  if ($port -eq 4747) { $port = 47821 }
  $env:ZEROHEAD_PORT = "$port"

  # A data folder, with files named as the ones an uninstaller deletes.
  New-Item -ItemType Directory -Path (Join-Path $data 'companies\one\memory'), (Join-Path $data 'updates') | Out-Null
  $bytes = New-Object byte[] 200000
  (New-Object Random 7).NextBytes($bytes)
  [IO.File]::WriteAllBytes((Join-Path $data 'instance.sqlite'), $bytes)
  [IO.File]::WriteAllText((Join-Path $data 'companies\one\memory\page.md'), "a page`n")
  foreach ($name in 'zerohead.exe', 'zerohead-desktop.exe', 'uninstall.exe') { [IO.File]::WriteAllText((Join-Path $data $name), 'mine') }
  $script:before = Get-State

  # The stand-in for the carried program.
  $standIn = Join-Path $tmp 'stand-in.exe'
  $log = Join-Path $tmp 'calls.txt'
  $env:STANDIN_LOG = $log
  Add-Type -OutputType ConsoleApplication -OutputAssembly $standIn -TypeDefinition @'
using System;
using System.IO;
public static class StandIn {
  public static int Main(string[] args) {
    string folder = AppDomain.CurrentDomain.BaseDirectory;
    string rest = File.Exists(Path.Combine(folder, "zerohead-desktop.exe")) ? " [app still there]" : " [app gone]";
    File.AppendAllText(Environment.GetEnvironmentVariable("STANDIN_LOG"), string.Join(" ", args) + rest + "\n");
    bool fails = Environment.GetEnvironmentVariable("STANDIN_FAILS") == "1";
    Console.WriteLine(fails ? "{\"ok\":false,\"error\":\"It did not work.\"}" : "{\"ok\":true,\"home\":\"C:\\\\data\"}");
    return fails ? 1 : 0;
  }
}
'@
  function Use-StandIn { Copy-Item -LiteralPath $standIn -Destination (Join-Path $app 'zerohead.exe') -Force }

  $manifest = [Text.Encoding]::ASCII.GetString([IO.File]::ReadAllBytes($setup))
  Check 'the setup asks for no administrator' ($manifest.Contains('level="asInvoker"') -and -not $manifest.Contains('requireAdministrator') -and -not $manifest.Contains('highestAvailable'))
  $manifest = $null

  Check 'a silent install works' ((Run $setup '/S') -eq 0)
  Test-Installed 'a silent install'
  Test-Data 'a silent install'
  $location = (Get-ItemProperty $uninstallKey).InstallLocation
  Check "Settings lists it at $location" ($location -eq "`"$app`"")
  Check 'it has its shortcuts' (@($links | Where-Object { Test-Path -LiteralPath $_ }).Count -eq 2)

  # Without this name on the Start menu entry Windows shows none of the app's notices.
  $entry = (New-Object -ComObject Shell.Application).Namespace((Split-Path $links[0])).ParseName('zerohead.lnk')
  Check 'its Start menu entry has the name for notices' ($entry.ExtendedProperty('System.AppUserModel.ID') -ceq 'app.zerohead.desktop')

  # Told to go to the data folder, and then with a registry that says it is there.
  Check 'a silent install with /D= works' ((Run $setup "/S /D=$data") -eq 0)
  Test-Installed 'an install told to go to the data folder'
  Test-Data 'an install told to go to the data folder'
  Set-ItemProperty $uninstallKey UninstallString "`"$data\uninstall.exe`""
  Set-ItemProperty $uninstallKey InstallLocation "`"$data`""
  Set-ItemProperty $ownKey '(default)' $data
  Check 'an upgrade works' ((Run $setup '/P /UPDATE') -eq 0)
  Test-Installed 'an upgrade'
  Test-Data 'an upgrade whose registry named it'
  Check 'and the registry names the right folder again' ((Get-ItemProperty $uninstallKey).UninstallString -eq "`"$app\uninstall.exe`"")

  # The uninstaller of an upgrade keeps the service.
  Use-StandIn
  $null = Run (Join-Path $app 'uninstall.exe') "/S /UPDATE _?=$app"
  Check 'uninstalling for an upgrade does not touch the service' (-not (Test-Path -LiteralPath $log))
  Check 'and keeps the shortcuts' (@($links | Where-Object { Test-Path -LiteralPath $_ }).Count -eq 2)
  Test-Data 'an uninstall for an upgrade'

  # A service that cannot be removed: nothing is.
  Check 'it installs again' ((Run $setup '/S') -eq 0)
  Use-StandIn
  $env:STANDIN_FAILS = '1'
  $code = Run (Join-Path $app 'uninstall.exe') "/S _?=$app"
  $env:STANDIN_FAILS = ''
  Check "a service that cannot be removed stops the uninstall (exit $code)" ($code -ne 0 -and (Test-Path -LiteralPath (Join-Path $app 'zerohead-desktop.exe')) -and (Test-Path $uninstallKey))
  Remove-Item -LiteralPath $log

  # The uninstaller in the data folder, as if it had been installed there.
  $lost = Join-Path $tmp 'uninstall.exe'
  Copy-Item -LiteralPath (Join-Path $app 'uninstall.exe') -Destination $lost
  $code = Run $lost "/S _?=$data"
  Check "an uninstaller pointed at the data folder refuses (exit $code)" ($code -ne 0 -and -not (Test-Path -LiteralPath $log))
  Test-Data 'an uninstaller pointed at it'

  # A real uninstall, also with the switch that deletes app data in Tauri's own uninstaller.
  New-Item -ItemType Directory -Force -Path (Join-Path $own 'EBWebView') | Out-Null
  $null = Run (Join-Path $app 'uninstall.exe') '/S /DELETEAPPDATA'
  for ($i = 0; $i -lt 120 -and (Test-Path -LiteralPath $own); $i++) { Start-Sleep -Milliseconds 500 }
  Start-Sleep -Seconds 2
  $calls = if (Test-Path -LiteralPath $log) { [IO.File]::ReadAllText($log).Trim() } else { '' }
  Check "uninstalling removes the service first ($calls)" ($calls -ceq 'service uninstall --from-app --json [app still there]')
  Test-Gone
  Test-Data 'an uninstall'

  # From here on the app as it is, on a first start.
  Check 'it installs again' ((Run $setup '/S') -eq 0)
  $userPath = Get-UserPath
  Start-App
  Test-SignedIn
  $answer = @(& (Join-Path $app 'zerohead.exe') service status --json)[-1] | ConvertFrom-Json
  Check 'its service runs, on the test port, from the test folder' ($answer.ok -and $answer.running -and $answer.ours -and $answer.answers -eq $version -and $answer.port -eq $port -and $answer.program.path -eq $installed)
  Check 'it is the scheduled task of the test' ($null -ne (Get-TestTask))
  $script:serverPid = Get-ListenerPid
  Test-Service 'its first start'
  Save-Screen 'windows-first-start'
  Check "the app starts at login ($(Get-LoginEntry))" (@(Get-LoginEntry).Count -eq 1)

  # The app closes at an upgrade, and the service goes on: the same process answers.
  Check 'an upgrade over the running app works' ((Run $setup '/P /UPDATE') -eq 0)
  Check 'the upgrade closes the app' ($script:appProcess.WaitForExit(5000))
  Test-Service 'an upgrade'
  $null = Run (Join-Path $app 'uninstall.exe') "/S /UPDATE _?=$app"
  Test-Service 'the uninstaller of an upgrade'
  Check 'it installs again' ((Run $setup '/S') -eq 0)
  Test-Service 'another install'
  Test-Data 'all of that with a real service'
  # Opened again it is still the same device, and uninstalling closes it.
  Start-App
  Test-SignedIn
  Save-Screen 'windows-after-upgrade'

  Uninstall
  Check 'the uninstaller closes the running app' ($script:appProcess.WaitForExit(5000))
  Test-Gone
  Check 'it no longer starts at login' (@(Get-LoginEntry).Count -eq 0)
  Check 'the scheduled task is gone' ($null -eq (Get-TestTask))
  Check 'its process has ended and nothing answers' (-not (Get-Process -Id $script:serverPid -ErrorAction SilentlyContinue) -and (Get-ListenerPid) -eq 0)
  Check 'the installed server is gone' (-not (Test-Path -LiteralPath $installed))
  Check "the user's PATH is as it was" ((Get-UserPath) -ceq $userPath)
  Check "the service's own data is kept" ((Test-Path -LiteralPath (Join-Path $env:ZEROHEAD_HOME 'instance.sqlite')) -and (Get-Item -LiteralPath (Join-Path $env:ZEROHEAD_HOME 'instance.sqlite')).Length -gt 0)
  Test-Data 'everything'
} finally {
  if ($script:appProcess -and -not $script:appProcess.HasExited) { $script:appProcess.Kill() }
  Get-ScheduledTask -TaskPath '\zerohead\' -TaskName $service -ErrorAction SilentlyContinue | ForEach-Object {
    $_ | Stop-ScheduledTask
    $_ | Unregister-ScheduledTask -Confirm:$false
  }
  if ($null -ne $userPath -and (Get-UserPath) -cne $userPath) { Set-ItemProperty HKCU:\Environment Path $userPath -Type ExpandString }
  Get-Process | Where-Object { try { $_.Path -and $_.Path.StartsWith($tmp, [StringComparison]::OrdinalIgnoreCase) } catch { $false } } | Stop-Process -Force
  Start-Sleep -Seconds 1
  # All of these are this test's: none existed when it began.
  Remove-Item -LiteralPath $data, $app, $own, $tmp -Recurse -Force -ErrorAction SilentlyContinue
  Remove-ItemProperty $runKeys -Name zerohead -ErrorAction SilentlyContinue
  Remove-Item -Path $uninstallKey, $ownKey -Recurse -Force -ErrorAction SilentlyContinue
  $links | Where-Object { Test-Path -LiteralPath $_ } | Remove-Item -Force
}
if ($script:failures) { Write-Host "$($script:failures) check(s) failed."; exit 1 }
Write-Host 'All Windows desktop checks passed.'
