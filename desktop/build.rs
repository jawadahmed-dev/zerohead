use std::path::Path;

/// What the setup page takes from the design package. It is copied, because the page may load
/// nothing from outside the app.
const DESIGN: [&str; 3] = ["tokens.css", "fonts.css", "landscape.css"];

fn main() {
    let from = Path::new("../design");
    let to = Path::new("ui/design");
    for folder in ["fonts", "art"] {
        std::fs::create_dir_all(to.join(folder)).expect("ui/design could not be made");
    }
    for name in DESIGN {
        copy(&from.join(name), &to.join(name));
    }
    for (folder, wanted) in [("fonts", "woff2"), ("art", "webp")] {
        let files = std::fs::read_dir(from.join(folder))
            .unwrap_or_else(|error| panic!("../design/{folder}: {error}"));
        for file in files {
            let file = file.expect("a file of the design package").path();
            if file.extension().is_some_and(|kind| kind == wanted) {
                copy(&file, &to.join(folder).join(file.file_name().unwrap()));
            }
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
