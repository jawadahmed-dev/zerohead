//! Invoked from outside the app directory. The version of the service is a ceiling,
//! never evidence of a valid release. No service or database access in this process.
use semver::Version;
use std::io::{self, Read, Write};
use std::path::PathBuf;
use zerohead_update::{Outcome, Updater};

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let mut args = std::env::args_os().skip(1);
    let ceiling = args.next().ok_or("missing service version")?;
    let ceiling = Version::parse(ceiling.to_str().ok_or("invalid version")?)?;
    let updater = Updater::new(env!("CARGO_PKG_VERSION"))?.desktop();
    let Outcome::Available(release) = updater.check() else {
        return Ok(());
    };
    if release.version() > &ceiling {
        return Ok(());
    }
    let Some(path) = args.next() else {
        println!("package {}", release.version());
        return Ok(());
    };
    let app = PathBuf::from(path);
    if !app.is_absolute() || app.is_symlink() {
        return Err("unexpected app path".into());
    }
    if cfg!(target_os = "linux") {
        let mut header = [0; 11];
        std::fs::File::open(&app)?.read_exact(&mut header)?;
        if &header[8..] != b"AI\x02" {
            return Err("not an AppImage".into());
        }
    } else {
        let helper = if cfg!(windows) {
            "app/resources/zerohead-app-update.exe"
        } else {
            "Contents/app/resources/zerohead-app-update"
        };
        if std::fs::read(app.join(helper))? != std::fs::read(std::env::current_exe()?)? {
            return Err("not this installation".into());
        }
    }
    let staged = updater.stage_app(&release, &app)?;
    println!("ready {}", release.version());
    io::stdout().flush()?;
    // Only a normal quit sends the acknowledgement. EOF comes when the JVM exits.
    let mut answer = String::new();
    io::stdin().take(16).read_to_string(&mut answer)?;
    if answer == "quit\n" {
        staged.replace()?;
        #[cfg(windows)]
        std::process::Command::new("reg.exe")
            .args([
                "add",
                r"HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\zerohead",
                "/v",
                "DisplayVersion",
                "/d",
                &release.version().to_string(),
                "/reg:64",
                "/f",
            ])
            .status()?;
    }
    Ok(())
}
