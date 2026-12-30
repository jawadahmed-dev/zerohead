use base64::{Engine as _, engine::general_purpose::STANDARD};
use std::{env, fs, path::Path};

fn main() {
    let design = Path::new("../../design");
    println!("cargo:rerun-if-changed=../../design/fonts.css");
    println!("cargo:rerun-if-changed=../../design/fonts");
    let mut css = fs::read_to_string(design.join("fonts.css")).unwrap();
    for entry in fs::read_dir(design.join("fonts")).unwrap() {
        let path = entry.unwrap().path();
        if path.extension().is_some_and(|ext| ext == "woff2") {
            let name = path.file_name().unwrap().to_str().unwrap();
            let data = STANDARD.encode(fs::read(&path).unwrap());
            css = css.replace(
                &format!("./fonts/{name}"),
                &format!("data:font/woff2;base64,{data}"),
            );
        }
    }
    assert!(!css.contains("./fonts/"));
    fs::write(
        Path::new(&env::var_os("OUT_DIR").unwrap()).join("page-fonts.css"),
        css,
    )
    .unwrap();
}
