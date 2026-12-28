//! The user's own `PATH` on Windows (`HKCU\Environment`), as `site/public/install.ps1` changes it:
//! no administrator rights, entries such as `%USERPROFILE%\bin` stay as they are written. On macOS
//! and Linux the shell's files set `PATH`, and zerohead leaves those alone: there every function
//! here does nothing.

use std::ffi::OsString;
use std::io;
use std::path::Path;

/// Adds `folder` at the end unless it is there. Says whether anything changed.
pub fn add(folder: &Path) -> io::Result<bool> {
    edit(folder, false)
}

/// Takes `folder` out. Says whether it was there.
pub fn remove(folder: &Path) -> io::Result<bool> {
    edit(folder, true)
}

#[cfg(not(windows))]
fn edit(_: &Path, _: bool) -> io::Result<bool> {
    Ok(false)
}

/// The `PATH` a program started from now on gets on Windows: the computer's, then the user's. This
/// process may have started before either changed. `None` elsewhere, or when it cannot be read.
pub fn current() -> Option<OsString> {
    #[cfg(windows)]
    return windows::current();
    #[cfg(not(windows))]
    None
}

#[cfg(windows)]
use windows::edit;

#[cfg(windows)]
mod windows {
    use std::ffi::OsString;
    use std::io;
    use std::os::windows::process::CommandExt as _;
    use std::path::Path;
    use std::process::Command;

    /// No console window for PowerShell.
    const CREATE_NO_WINDOW: u32 = 0x0800_0000;

    /// The folder comes in a variable, so nothing in its name is read as PowerShell. Setting and
    /// removing another variable tells open programs that the environment changed.
    const EDIT: &str = r"$ErrorActionPreference = 'Stop'
$folder = $env:ZEROHEAD_PATH_FOLDER.TrimEnd('\')
$key = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment', $true)
$raw = ''
$kind = [Microsoft.Win32.RegistryValueKind]::ExpandString
if ($key.GetValueNames() -contains 'Path') {
  $raw = [string]$key.GetValue('Path', '', [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
  $kind = $key.GetValueKind('Path')
}
$entries = @($raw -split ';')
$there = @($entries | Where-Object { $_.TrimEnd('\') -ieq $folder }).Count -gt 0
if ($env:ZEROHEAD_PATH_REMOVE -eq '1') {
  if (-not $there) { 'same'; exit 0 }
  $kept = @($entries | Where-Object { $_.TrimEnd('\') -ine $folder }) -join ';'
  if ($kept -eq '') { $key.DeleteValue('Path') } else { $key.SetValue('Path', $kept, $kind) }
} else {
  if ($there) { 'same'; exit 0 }
  $added = $folder
  if ($raw -ne '') { $added = $raw + ';' + $folder }
  $key.SetValue('Path', $added, $kind)
}
$key.Close()
[Environment]::SetEnvironmentVariable('ZEROHEAD_INSTALL_NOTICE', '1', 'User')
[Environment]::SetEnvironmentVariable('ZEROHEAD_INSTALL_NOTICE', $null, 'User')
'changed'";

    /// Written as hex, so no console code page changes a letter.
    const READ: &str = r"$both = @([Environment]::GetEnvironmentVariable('Path', 'Machine'), [Environment]::GetEnvironmentVariable('Path', 'User')) -join ';'
[BitConverter]::ToString([Text.Encoding]::UTF8.GetBytes($both))";

    fn powershell(script: &str, env: &[(&str, &std::ffi::OsStr)]) -> io::Result<String> {
        let output = Command::new("powershell.exe")
            .args(["-NoProfile", "-NonInteractive", "-Command", script])
            .envs(env.iter().copied())
            .creation_flags(CREATE_NO_WINDOW)
            .output()?;
        if !output.status.success() {
            return Err(io::Error::other(format!(
                "PowerShell could not change your PATH: {}",
                String::from_utf8_lossy(&output.stderr).trim()
            )));
        }
        Ok(String::from_utf8_lossy(&output.stdout).trim().to_owned())
    }

    pub(super) fn edit(folder: &Path, remove: bool) -> io::Result<bool> {
        let remove = if remove { "1" } else { "0" };
        let said = powershell(
            EDIT,
            &[
                ("ZEROHEAD_PATH_FOLDER", folder.as_os_str()),
                ("ZEROHEAD_PATH_REMOVE", remove.as_ref()),
            ],
        )?;
        Ok(said.ends_with("changed"))
    }

    pub(super) fn current() -> Option<OsString> {
        let hex = powershell(READ, &[]).ok()?;
        let bytes = hex
            .split('-')
            .map(|pair| u8::from_str_radix(pair, 16))
            .collect::<Result<Vec<u8>, _>>()
            .ok()?;
        String::from_utf8(bytes).ok().map(OsString::from)
    }
}
