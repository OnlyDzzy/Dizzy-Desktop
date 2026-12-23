use std::{env, path::PathBuf, process::Command};

fn main() {
    println!("cargo:rerun-if-changed=src/gles.c");
    if env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("android") {
        return;
    }
    let clang = env::var_os("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER").expect("Android NDK clang");
    let object = PathBuf::from(env::var_os("OUT_DIR").unwrap()).join("gles.o");
    assert!(Command::new(clang)
        .args(["-std=c11", "-Wall", "-Wextra", "-Werror", "-fPIC", "-O2", "-c", "src/gles.c", "-o"])
        .arg(&object).status().unwrap().success());
    println!("cargo:rustc-link-arg-cdylib={}", object.display());
    for name in ["EGL", "GLESv3", "log"] {
        println!("cargo:rustc-link-lib={name}");
    }
}
