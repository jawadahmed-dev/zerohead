use std::path::Path;

/// What the setup page takes from the design package. It is copied, because the page may load
/// nothing from outside the app.
const DESIGN: [&str; 3] = ["tokens.css", "fonts.css", "ridge-small.webp"];

fn main() {
    let from = Path::new("../design");
    let to = Path::new("ui/design");
    std::fs::create_dir_all(to.join("fonts")).expect("ui/design could not be made");
    for name in DESIGN {
        copy(&from.join(name), &to.join(name));
    }
    for font in std::fs::read_dir(from.join("fonts")).expect("../design/fonts is missing") {
        let font = font.expect("../design/fonts could not be read").path();
        if font.extension().is_some_and(|kind| kind == "woff2") {
            copy(&font, &to.join("fonts").join(font.file_name().unwrap()));
        }
    }
    println!("cargo:rerun-if-changed=../design");
    println!("cargo:rerun-if-env-changed=ZEROHEAD_DESKTOP_UPDATE_KEY");

    // Naming the commands gives each a permission, so a window without the capability is refused.
    tauri_build::try_build(
        tauri_build::Attributes::new()
            .app_manifest(tauri_build::AppManifest::new().commands(&["setup_view", "setup_act"])),
    )
    .expect("the app could not be prepared");
}

/// Only a changed file is written, or every build would start the next one again.
fn copy(from: &Path, to: &Path) {
    let new = std::fs::read(from).unwrap_or_else(|error| panic!("{}: {error}", from.display()));
    if std::fs::read(to).is_ok_and(|old| old == new) {
        return;
    }
    std::fs::write(to, new).unwrap_or_else(|error| panic!("{}: {error}", to.display()));
}
