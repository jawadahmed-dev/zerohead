# Only the portable folder identified by this Linux trial. No shell registrations or setup program.
param(
    [ValidateSet('start','stop','status','remove')] [string]$Action,
    [ValidatePattern('^[a-f0-9]{32}$')] [string]$Marker,
    [string]$Archive, [string]$Program, [string]$Data, [string]$Distribution, [int]$Port
)
$ErrorActionPreference = 'Stop'
if (!$Marker -or !$env:LOCALAPPDATA) { throw 'Missing trial folder name.' }
# Keep the path short for the Java launcher. The full marker still has to agree.
$root = Join-Path $env:LOCALAPPDATA "zerohead-trial-$($Marker.Substring(0,8))"
$owner = Join-Path $root 'owner'
$receipt = Join-Path $root 'process'
$app = Join-Path $root 'zerohead trial'
$exe = Join-Path $app 'zerohead trial.exe'
$window = Join-Path $root 'choices\zerohead-trial\window.pid'

function Check-Folder($Path) {
    if ((Get-Item -Force -LiteralPath $Path).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw 'The trial folder contains a link.'
    }
}
if (!(Test-Path -LiteralPath $root)) {
    if ($Action -ne 'start') { 'stopped'; exit 0 }
    $null = New-Item -ItemType Directory -Path $root
    [IO.File]::WriteAllText($owner, $Marker)
}
Check-Folder $root
if ([IO.File]::ReadAllText($owner) -cne $Marker) { throw 'Wrong folder.' }
foreach ($child in Get-ChildItem -LiteralPath $root -Force) { Check-Folder $child.FullName }

function Running {
    if (Test-Path -LiteralPath $receipt) {
        $number, $ticks = [IO.File]::ReadAllText($receipt).Split(':')
        $it = Get-Process -Id ([int]$number) -ErrorAction SilentlyContinue
        if ($it -and $it.Path -eq $exe -and $it.StartTime.ToUniversalTime().Ticks -eq [long]$ticks) { return $it }
    }
}
function Save-Process($Child) {
    [IO.File]::WriteAllText($receipt, "$($Child.Id):$($Child.StartTime.ToUniversalTime().Ticks)")
}

# Java 21 records the builder's absolute class paths. A different PC cannot use
# those paths. Warm the cache once with the packed runtime and a disposable app
# folder, never the owner's settings. No compiler, download or service setup.
function Place-Archive {
    if (Test-Path -LiteralPath "$root/cache-ready") { return }
    $options = $env:JAVA_TOOL_OPTIONS
    $env:ZEROHEAD_APP_HOME = Join-Path $root 'warmup'
    try {
        $env:JAVA_TOOL_OPTIONS = '-Xshare:off -XX:DumpLoadedClassList=window.lst'
        $warm = Start-Process -FilePath $exe -WorkingDirectory $root -ArgumentList '--check','--offscreen' -PassThru -Wait
        if ($warm.ExitCode -ne 0) { throw 'The trial could not open.' }
        $env:JAVA_TOOL_OPTIONS = '-Xshare:dump -XX:SharedClassListFile=window.lst'
        $dump = Start-Process -FilePath $exe -WorkingDirectory $root -PassThru -Wait
        if ($dump.ExitCode -eq 0) { [IO.File]::WriteAllText("$root/cache-ready", $Marker) }
    } finally { $env:JAVA_TOOL_OPTIONS = $options }
}

$running = Running
if ($Action -eq 'status') {
    if ($running) { 'running' } else { 'stopped' }
    exit 0
}
if ($Action -eq 'start') {
    if ($running) { throw 'The window is open already.' }
    if ($Port) {
        if ($Port -le 1024 -or $Port -gt 65535 -or $Port -eq 4747 -or $Port -eq 47932) { throw 'Wrong address.' }
        $client = New-Object Net.WebClient
        $client.Proxy = $null
        try {
            $null = $client.DownloadString('http://127.0.0.1:47932/health')
            $null = $client.DownloadString("http://127.0.0.1:$Port/api/health")
        } finally { $client.Dispose() }
        # Match the app's direct WSL invocation, without printing the answer.
        $access = & wsl.exe -d $Distribution -e $Program --home $Data access --json | ConvertFrom-Json
        if ($LASTEXITCODE -ne 0 -or $access.url -ne "http://127.0.0.1:$Port") { throw 'Cannot reach the trial in Linux.' }
    }
    if (!(Test-Path -LiteralPath $exe)) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [IO.Compression.ZipFile]::ExtractToDirectory($Archive, $root)
        $times = Get-Content -LiteralPath (Join-Path $app 'times.json') -Raw | ConvertFrom-Json
        foreach ($jar in Get-ChildItem -LiteralPath (Join-Path $app 'app') -Filter '*.jar') {
            $jar.LastWriteTimeUtc = [DateTimeOffset]::FromUnixTimeSeconds($times.($jar.Name)).UtcDateTime
        }
    }
    $env:ZEROHEAD_TRIAL_PROGRAM = $Program
    $env:ZEROHEAD_TRIAL_DISTRO = $Distribution
    $env:ZEROHEAD_HOME = $Data
    Place-Archive
    $env:ZEROHEAD_APP_HOME = Join-Path $root 'choices'
    $null = [IO.Directory]::CreateDirectory((Split-Path $window))
    [IO.File]::Delete($window)
    $watch = New-Object IO.FileSystemWatcher (Split-Path $window), 'window.pid'
    try {
        $child = Start-Process -FilePath $exe -WorkingDirectory $root -PassThru
        Save-Process $child
        $deadline = [DateTime]::UtcNow.AddSeconds(90)
        do {
            # The creation notice can come before the JVM releases its handle.
            $number = try { [IO.File]::ReadAllText($window) } catch [IO.IOException] { $null }
            if ($number) { break }
            if ($child.HasExited -or [DateTime]::UtcNow -gt $deadline) { throw 'No trial window.' }
            $null = $watch.WaitForChanged([IO.WatcherChangeTypes]::All, 1000)
        } while ($true)
        # Some jpackage versions keep a second launcher waiting on the JVM.
        $shown = Get-Process -Id ([int]$number)
        if ($shown.Path -ne $exe) { throw 'Wrong window.' }
        Save-Process $shown
    } catch {
        if ($child -and !$child.HasExited) { $child.Kill(); $null = $child.WaitForExit(15000) }
        throw
    } finally { $watch.Dispose() }
} elseif ($running) {
    $running.Kill()
    if (!$running.WaitForExit(15000)) { throw 'The trial is still open.' }
}
if ($Action -eq 'remove') {
    foreach ($child in Get-ChildItem -LiteralPath $root -Force -Recurse) { Check-Folder $child.FullName }
    # Keep the ownership file until the end, so an interrupted removal can be retried.
    foreach ($child in Get-ChildItem -LiteralPath $root -Force) {
        if ($child.FullName -ne $owner) { Remove-Item -LiteralPath $child.FullName -Recurse -Force }
    }
    [IO.File]::Delete($owner)
    [IO.Directory]::Delete($root)
}
