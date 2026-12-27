#!/usr/bin/env python3
"""Build all Kitsu native Android ABIs from Cargo.lock, with the pinned NDK.

No prebuilt .so or cargo-ndk is required. KITSU_NDK_BIN can point to the
official pinned NDK LLVM bin directory (also supports the local validation SDK).
"""
import argparse
import os
import pathlib
import platform
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
NDK_VERSION = "27.2.12479018"
NDK_BUILD = "12470979"
PLATFORM = "29"
RUST_VERSION = "1.91.1"
ABIS = {
    "arm64-v8a": ("aarch64-linux-android", "aarch64-linux-android"),
    "armeabi-v7a": ("armv7-linux-androideabi", "armv7a-linux-androideabi"),
    "x86_64": ("x86_64-linux-android", "x86_64-linux-android"),
    "x86": ("i686-linux-android", "i686-linux-android"),
}

def find_ndk():
    override = os.environ.get("KITSU_NDK_BIN")
    if override:
        return pathlib.Path(override).resolve()
    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    root = os.environ.get("ANDROID_NDK_HOME") or os.environ.get("ANDROID_NDK_ROOT")
    if not root and sdk:
        root = str(pathlib.Path(sdk) / "ndk" / NDK_VERSION)
    if not root:
        raise SystemExit("Set ANDROID_HOME or ANDROID_NDK_HOME for NDK " + NDK_VERSION)
    system = platform.system()
    tag = {"Linux": "linux-x86_64", "Windows": "windows-x86_64", "Darwin": "darwin-x86_64"}.get(system)
    if not tag:
        raise SystemExit("Unsupported NDK host: " + system)
    return pathlib.Path(root).resolve() / "toolchains" / "llvm" / "prebuilt" / tag / "bin"

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--output", type=pathlib.Path, required=True)
    p.add_argument("--target-dir", type=pathlib.Path, required=True)
    p.add_argument("--abis", default=",".join(ABIS))
    p.add_argument("--offline", action="store_true")
    args = p.parse_args()
    out, target_dir = args.output.resolve(), args.target_dir.resolve()
    abis = args.abis.split(",")
    if not abis or len(abis) != len(set(abis)) or any(a not in ABIS for a in abis):
        raise SystemExit("Unknown or duplicate ABI")
    ndk = find_ndk()
    win = os.name == "nt"
    clang = ndk / ("clang.exe" if win else "clang")
    version = subprocess.check_output([str(clang), "--version"], text=True)
    if NDK_BUILD not in version:
        raise SystemExit("Expected pinned NDK r27c build " + NDK_BUILD + ": " + version)
    cargo = shutil.which("cargo")
    if not cargo:
        candidate = pathlib.Path.home() / ".cargo" / "bin" / ("cargo.exe" if win else "cargo")
        if candidate.is_file():
            cargo = str(candidate)
    if not cargo:
        raise SystemExit("Install Rust with rustup and the targets in rust-toolchain.toml.")
    # Pin rustc as well as Cargo; a different compiler can change binary output.
    rust_version = subprocess.check_output([cargo, "+" + RUST_VERSION, "--version"], text=True)
    if not rust_version.startswith("cargo " + RUST_VERSION):
        raise SystemExit("Unexpected Cargo version: " + rust_version)
    env = os.environ.copy()
    env["CARGO_TARGET_DIR"] = str(target_dir)
    env["CARGO_INCREMENTAL"] = "0"
    # Avoid unintentional local RUSTFLAGS changes and remap host-specific paths.
    flags = ["-C", "link-arg=-Wl,-z,max-page-size=16384", "--remap-path-prefix=" + str(ROOT) + "=/kitsu", "--remap-path-prefix=" + str(target_dir) + "=/kitsu-target"]
    if env.get("CARGO_HOME"):
        flags.append("--remap-path-prefix=" + str(pathlib.Path(env["CARGO_HOME"]).resolve()) + "=/cargo")
    else:
        flags.append("--remap-path-prefix=" + str(pathlib.Path.home() / ".cargo") + "=/cargo")
    env.pop("RUSTFLAGS", None)
    env["CARGO_ENCODED_RUSTFLAGS"] = "\x1f".join(flags)
    out.mkdir(parents=True, exist_ok=True)
    for abi in abis:
        target, prefix = ABIS[abi]
        linker = ndk / (prefix + PLATFORM + "-clang" + (".cmd" if win else ""))
        if not linker.is_file():
            raise SystemExit("Missing NDK target linker: " + str(linker))
        env["CARGO_TARGET_" + target.replace("-", "_").upper() + "_LINKER"] = str(linker)
        cmd = [cargo, "+" + RUST_VERSION, "build", "--release", "--locked", "--target", target]
        if args.offline:
            cmd.append("--offline")
        subprocess.run(cmd, cwd=ROOT / "native" / "foxycore", env=env, check=True)
        src = target_dir / target / "release" / "libfoxycore.so"
        (out / abi).mkdir(exist_ok=True)
        shutil.copyfile(src, out / abi / "libfoxycore.so")
    # Disallow leftover binaries from a previous subset build.
    for directory in out.iterdir():
        if directory.is_dir() and directory.name in ABIS and directory.name not in abis:
            shutil.rmtree(directory)

if __name__ == "__main__":
    main()
