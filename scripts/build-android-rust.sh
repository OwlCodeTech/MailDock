#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

profile=()
abis=()
bindgen=true
while (( $# )); do
    case "$1" in
        --release|-Release) profile=(--release); shift ;;
        --skip-bindgen|-SkipBindgen) bindgen=false; shift ;;
        --abis|-Abis)
            shift
            while (( $# )) && [[ "$1" != -* ]]; do
                case "$1" in
                    arm64-v8a|armeabi-v7a|x86_64) abis+=("$1") ;;
                    *) echo "Unsupported ABI: $1" >&2; exit 2 ;;
                esac
                shift
            done
            ;;
        *) echo "Usage: $0 [--release] [--abis arm64-v8a armeabi-v7a x86_64] [--skip-bindgen]" >&2; exit 2 ;;
    esac
done
if (( ! ${#abis[@]} )); then abis=(arm64-v8a); fi

export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-${NDK_HOME:-}}"
if [[ -z "$ANDROID_NDK_HOME" ]]; then
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
    if [[ ! -d "$sdk/ndk" && -n "${LOCALAPPDATA:-}" ]]; then sdk="$LOCALAPPDATA/Android/Sdk"; fi
    if [[ ! -d "$sdk/ndk" && -d "$HOME/Library/Android/sdk/ndk" ]]; then sdk="$HOME/Library/Android/sdk"; fi
    latest=$(printf '%s\n' "$sdk"/ndk/* | awk -F/ '$NF ~ /^[0-9.]+$/ {print $NF}' |
        sort -t. -k1,1n -k2,2n -k3,3n | tail -n 1)
    ANDROID_NDK_HOME="$sdk/ndk/$latest"
fi
[[ -f "$ANDROID_NDK_HOME/source.properties" ]] || { echo 'Set ANDROID_NDK_HOME to an installed Android NDK.' >&2; exit 1; }

manifest=crates/maildock-uniffi/Cargo.toml
jni=android/app/src/main/jniLibs
targets=()
for abi in "${abis[@]}"; do targets+=(-t "$abi"); done
align_flags="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-z,common-page-size=16384"
if (( ${#profile[@]} )); then align_flags="$align_flags -C strip=symbols"; fi
CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS:+${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS} }${align_flags}" \
CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="${CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS:+${CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS} }${align_flags}" \
cargo ndk "${targets[@]}" --platform 26 -o "$jni" build --manifest-path "$manifest" --lib "${profile[@]}"
if $bindgen; then
    # Release Android .so is stripped (-C strip=symbols), which removes ELF .symtab needed by uniffi-bindgen.
    # Build the unstripped host cdylib instead so bindgen always reads complete UniFFI metadata.
    cargo build --manifest-path "$manifest" --lib
    target_dir="${CARGO_TARGET_DIR:-target}"
    case "$(uname -s)" in
        Darwin*) host_lib="$target_dir/debug/libmaildock_uniffi.dylib" ;;
        MINGW*|MSYS*|CYGWIN*) host_lib="$target_dir/debug/maildock_uniffi.dll" ;;
        *) host_lib="$target_dir/debug/libmaildock_uniffi.so" ;;
    esac
    [[ -f "$host_lib" ]] || { echo "Host UniFFI library not found at $host_lib" >&2; exit 1; }
    cargo run --manifest-path "$manifest" --bin uniffi-bindgen -- generate \
        --library "$host_lib" --language kotlin --out-dir android/app/src/main/java --no-format
    # UniFFI 0.28 emits Throwable.message twice for errors with a message field.
    file=android/app/src/main/java/uniffi/maildock_uniffi/maildock_uniffi.kt
    sed -e '/^[[:space:]]*override val message$/d' -e '/^[[:space:]]*get() = "message=/d' \
        -e 's/^\([[:space:]]*\)val `message`: kotlin\.String/\1override val `message`: kotlin.String/' \
        -e 's/[[:space:]]*$//' "$file" > "$file.tmp"
    mv "$file.tmp" "$file"
fi
