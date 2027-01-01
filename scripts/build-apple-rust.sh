#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

profile="release"
targets_csv="ios,ios-sim,macos"
skip_bindgen=false

usage() {
    echo "Usage: $0 [--release|--debug] [--targets ios,ios-sim,macos] [--skip-bindgen]" >&2
    exit 2
}

while (( $# )); do
    case "$1" in
        --release)
            profile="release"
            shift
            ;;
        --debug)
            profile="debug"
            shift
            ;;
        --targets)
            shift
            (( $# )) || usage
            targets_csv="$1"
            shift
            ;;
        --targets=*)
            targets_csv="${1#--targets=}"
            shift
            ;;
        --skip-bindgen)
            skip_bindgen=true
            shift
            ;;
        -h|--help)
            usage
            ;;
        *)
            echo "Unknown option: $1" >&2
            usage
            ;;
    esac
done

want_ios=false
want_ios_sim=false
want_macos=false

IFS=',' read -r -a requested_targets <<< "$targets_csv"
for raw_target in "${requested_targets[@]}"; do
    target="${raw_target//[[:space:]]/}"
    [[ -z "$target" ]] && continue
    case "$target" in
        ios) want_ios=true ;;
        ios-sim) want_ios_sim=true ;;
        macos) want_macos=true ;;
        *)
            echo "Unsupported Apple target: $target (expected ios, ios-sim, macos)" >&2
            exit 2
            ;;
    esac
done

if ! $want_ios && ! $want_ios_sim && ! $want_macos; then
    echo "At least one target must be selected via --targets" >&2
    exit 2
fi

export IPHONEOS_DEPLOYMENT_TARGET="${IPHONEOS_DEPLOYMENT_TARGET:-17.0}"
export MACOSX_DEPLOYMENT_TARGET="${MACOSX_DEPLOYMENT_TARGET:-14.0}"

manifest="crates/maildock-uniffi/Cargo.toml"
target_dir="${CARGO_TARGET_DIR:-target}"
generated_dir="apple/Generated"
xcframework_path="apple/Frameworks/MailDockCoreFFI.xcframework"

profile_flags=()
if [[ "$profile" == "release" ]]; then
    profile_flags=(--release)
fi

if ! $skip_bindgen; then
    echo "==> Building host maildock-uniffi for UniFFI Swift bindgen..."
    cargo build --manifest-path "$manifest" --lib
    case "$(uname -s)" in
        Darwin*) host_lib="$target_dir/debug/libmaildock_uniffi.dylib" ;;
        MINGW*|MSYS*|CYGWIN*) host_lib="$target_dir/debug/maildock_uniffi.dll" ;;
        *) host_lib="$target_dir/debug/libmaildock_uniffi.so" ;;
    esac
    if [[ ! -f "$host_lib" ]]; then
        echo "Host UniFFI library not found at $host_lib" >&2
        exit 1
    fi
    mkdir -p "$generated_dir"
    echo "==> Generating Swift UniFFI bindings into $generated_dir..."
    cargo run --manifest-path "$manifest" --bin uniffi-bindgen -- generate \
        --library "$host_lib" \
        --language swift \
        --out-dir "$generated_dir" \
        --no-format
fi

if [[ ! -f "$generated_dir/maildock_uniffiFFI.h" || ! -f "$generated_dir/maildock_uniffiFFI.modulemap" ]]; then
    echo "Missing generated UniFFI FFI headers in $generated_dir" >&2
    exit 1
fi

staging_dir="$(mktemp -d)"
trap 'rm -rf "$staging_dir"' EXIT

headers_dir="$staging_dir/headers"
mkdir -p "$headers_dir"
cp "$generated_dir/maildock_uniffiFFI.h" "$headers_dir/maildock_uniffiFFI.h"
cp "$generated_dir/maildock_uniffiFFI.modulemap" "$headers_dir/module.modulemap"

xcframework_args=()

if $want_ios; then
    echo "==> Building staticlib for aarch64-apple-ios ($profile)..."
    cargo build --manifest-path "$manifest" --lib "${profile_flags[@]}" --target aarch64-apple-ios
    ios_lib="$target_dir/aarch64-apple-ios/$profile/libmaildock_uniffi.a"
    xcframework_args+=(-library "$ios_lib" -headers "$headers_dir")
fi

if $want_ios_sim; then
    echo "==> Building staticlib for aarch64-apple-ios-sim ($profile)..."
    cargo build --manifest-path "$manifest" --lib "${profile_flags[@]}" --target aarch64-apple-ios-sim
    ios_sim_lib="$target_dir/aarch64-apple-ios-sim/$profile/libmaildock_uniffi.a"
    xcframework_args+=(-library "$ios_sim_lib" -headers "$headers_dir")
fi

if $want_macos; then
    echo "==> Building universal staticlib for macOS (arm64 + x86_64, $profile)..."
    cargo build --manifest-path "$manifest" --lib "${profile_flags[@]}" --target aarch64-apple-darwin
    cargo build --manifest-path "$manifest" --lib "${profile_flags[@]}" --target x86_64-apple-darwin
    macos_arm_lib="$target_dir/aarch64-apple-darwin/$profile/libmaildock_uniffi.a"
    macos_x86_lib="$target_dir/x86_64-apple-darwin/$profile/libmaildock_uniffi.a"
    macos_universal_lib="$staging_dir/libmaildock_uniffi_macos.a"
    lipo -create "$macos_arm_lib" "$macos_x86_lib" -output "$macos_universal_lib"
    xcframework_args+=(-library "$macos_universal_lib" -headers "$headers_dir")
fi

echo "==> Packaging $xcframework_path..."
mkdir -p "$(dirname "$xcframework_path")"
rm -rf "$xcframework_path"
xcodebuild -create-xcframework "${xcframework_args[@]}" -output "$xcframework_path"

echo "==> Done: $xcframework_path"
