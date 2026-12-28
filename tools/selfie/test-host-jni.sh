#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
project=$PWD
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd native/foxycore
cargo build --release "${@}"
target="${CARGO_TARGET_DIR:-$PWD/target}"
javac -d "$tmp" "$project/tools/selfie/NativeCore.java"
java -Djava.library.path="$target/release" -cp "$tmp" com.example.procam.NativeCore
