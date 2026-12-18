#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p ../build/pocket/src
cp Cargo.toml ../build/pocket/
cp lib.rs ../build/pocket/src/
cd ../build/pocket
mkdir -p upstream
curl -fLsS --retry 3 https://codeload.github.com/kyutai-labs/pocket-tts/tar.gz/046e5cbb9fe36424d36922533b6f93a05ea68aaf | tar xz --strip-components=1 -C upstream
cp upstream/rust/Cargo.lock .
python ../../pocket/prepare.py
rustup target add aarch64-linux-android
tool="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CC_aarch64_linux_android="$tool/aarch64-linux-android26-clang"
export AR_aarch64_linux_android="$tool/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo build --release --target aarch64-linux-android
mkdir -p ../../app/src/main/jniLibs/arm64-v8a
cp target/aarch64-linux-android/release/libfishpocket.so ../../app/src/main/jniLibs/arm64-v8a/
