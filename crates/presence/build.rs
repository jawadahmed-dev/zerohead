//! For Windows: only the system's own folder is searched for libraries, also for those that are
//! loaded before `main`, so that nobody can put one of their own beside the program.
//! <https://learn.microsoft.com/en-us/cpp/build/reference/dependentloadflag>
//!
//! For macOS: builds `src/enclave/enclave.swift` and links it. CryptoKit has no C interface, and
//! it is the documented way to keep a Secure Enclave key without the keychain (see
//! `src/enclave.rs`). Needs only Xcode's command line tools.

use std::path::{Path, PathBuf};
use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    println!("cargo:rerun-if-changed=src/enclave/enclave.swift");
    println!("cargo:rerun-if-changed=src/enclave/Info.plist");
    println!("cargo:rerun-if-env-changed=MACOSX_DEPLOYMENT_TARGET");
    let target = |name: &str| std::env::var(name).unwrap_or_default();
    if target("CARGO_CFG_TARGET_OS") == "windows" && target("CARGO_CFG_TARGET_ENV") == "msvc" {
        // LOAD_LIBRARY_SEARCH_SYSTEM32
        println!("cargo:rustc-link-arg-bins=/DEPENDENTLOADFLAG:0x800");
    }
    if target("CARGO_CFG_TARGET_OS") != "macos" {
        return;
    }
    // `scripts/cross-lint.sh` checks the Rust code for a Mac from Linux. It links nothing.
    if !cfg!(target_os = "macos") {
        return;
    }
    let out = PathBuf::from(std::env::var_os("OUT_DIR").expect("cargo sets OUT_DIR"));
    let arch = match std::env::var("CARGO_CFG_TARGET_ARCH").as_deref() {
        Ok("aarch64") => "arm64",
        _ => "x86_64",
    };
    let system = std::env::var("MACOSX_DEPLOYMENT_TARGET").unwrap_or_else(|_| "11.0".to_owned());
    let sdk = xcrun(&["--sdk", "macosx", "--show-sdk-path"]);
    let swiftc = xcrun(&["--sdk", "macosx", "--find", "swiftc"]);

    let status = Command::new(&swiftc)
        .args(["-emit-library", "-static", "-parse-as-library", "-O"])
        .args(["-swift-version", "5", "-module-name", "ZeroheadPresence"])
        .args(["-target", &format!("{arch}-apple-macosx{system}")])
        .args(["-sdk", &sdk, "-o"])
        .arg(out.join("libzerohead_enclave.a"))
        .arg("src/enclave/enclave.swift")
        .status()
        .expect("swiftc could not be started");
    assert!(status.success(), "swiftc could not build enclave.swift");

    println!("cargo:rustc-link-search=native={}", out.display());
    println!("cargo:rustc-link-lib=static=zerohead_enclave");
    // Swift's own library is part of macOS. The compiler's folder has the small compatibility
    // libraries that a program for an older macOS asks for.
    println!("cargo:rustc-link-search=native={sdk}/usr/lib/swift");
    if let Some(usr) = Path::new(&swiftc).parent().and_then(Path::parent) {
        println!(
            "cargo:rustc-link-search=native={}",
            usr.join("lib/swift/macosx").display()
        );
    }
    for framework in ["CryptoKit", "Foundation", "LocalAuthentication", "Security"] {
        println!("cargo:rustc-link-lib=framework={framework}");
    }
    // The name macOS shows on its question comes from here, because this program has no bundle.
    let plist = Path::new(&std::env::var("CARGO_MANIFEST_DIR").expect("cargo sets it"))
        .join("src/enclave/Info.plist");
    println!(
        "cargo:rustc-link-arg-bins=-Wl,-sectcreate,__TEXT,__info_plist,{}",
        plist.display()
    );
}

fn xcrun(args: &[&str]) -> String {
    let output = Command::new("xcrun")
        .args(args)
        .output()
        .expect("xcrun could not be started: install Xcode's command line tools");
    assert!(output.status.success(), "xcrun {args:?} failed");
    String::from_utf8(output.stdout)
        .expect("xcrun answers in UTF-8")
        .trim()
        .to_owned()
}
