use base64::{Engine as _, engine::general_purpose::STANDARD};
use std::{env, fs, path::PathBuf};

fn main() {
    println!("cargo:rerun-if-changed=../../design/fonts.css");
    println!("cargo:rerun-if-changed=../../design/fonts");
    println!("cargo:rerun-if-changed=native");
    println!("cargo:rerun-if-env-changed=WEBVIEW2_SDK");
    println!("cargo:rerun-if-env-changed=ZEROHEAD_BUILD_PAGE");
    println!("cargo:rustc-check-cfg=cfg(system_view)");
    let mut css = fs::read_to_string("../../design/fonts.css").unwrap();
    for entry in fs::read_dir("../../design/fonts").unwrap() {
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
        PathBuf::from(env::var_os("OUT_DIR").unwrap()).join("fonts.css"),
        css,
    )
    .unwrap();

    // A workspace lint or cross-check needs no native SDK. Packaging always requires it.
    let required = env::var_os("ZEROHEAD_BUILD_PAGE").is_some();
    if env::var_os("TARGET") != env::var_os("HOST") {
        assert!(!required);
        return;
    }
    let mut build = cc::Build::new();
    match env::var("CARGO_CFG_TARGET_OS").unwrap().as_str() {
        "linux" => {
            let Ok(lib) = pkg_config::Config::new().probe("webkit2gtk-4.1") else {
                assert!(!required, "Install libwebkit2gtk-4.1-dev");
                return;
            };
            build
                .includes(lib.include_paths)
                .file("native/linux.c")
                .file("native/loader_linux.c");
        }
        "macos" => {
            println!("cargo:rustc-link-lib=framework=Cocoa");
            println!("cargo:rustc-link-lib=framework=WebKit");
            build
                .flag("-fobjc-arc")
                .file("native/mac.m")
                .file("native/loader_mac.m");
        }
        "windows" => {
            let Some(sdk) = env::var_os("WEBVIEW2_SDK") else {
                assert!(!required, "Set WEBVIEW2_SDK to the unpacked WebView2 SDK");
                return;
            };
            let native = PathBuf::from(sdk).join("build/native");
            println!(
                "cargo:rustc-link-search=native={}",
                native.join("x64").display()
            );
            for lib in [
                "WebView2LoaderStatic",
                "ole32",
                "user32",
                "shlwapi",
                "version",
                "advapi32",
                "shell32",
                "oleaut32",
                "gdi32",
                "gdiplus",
                "dwmapi",
            ] {
                println!("cargo:rustc-link-lib={lib}");
            }
            build
                .cpp(true)
                .include(native.join("include"))
                .flag("/std:c++17")
                .flag("/EHsc")
                .file("native/windows.cpp")
                .file("native/loader_windows.cpp");
        }
        _ => {
            assert!(!required);
            return;
        }
    }
    build.compile("page_view");
    println!("cargo:rustc-cfg=system_view");
}
