#!/usr/bin/env bash
# Rebuilds the two Rust visual-novel engines KireiBox bundles, Android arm64 only:
#   libsiglus.so  <- siglus_rs (game_launcher crate: SiglusEngine, RealLive, AVG32, UK2), MPL-2.0,
#                    with tools/patches/siglus_rs-localized-scene.patch and siglus_rs-android-system-font.patch
#   librfvp.so    <- rfvp (rfvp crate), MPL-2.0, with tools/patches/rfvp-android-system-font.patch
# siglus_rs is built from game_launcher, as upstream's own Android app does: one library holds the
# siglus_android_* host ABI (from siglus_scene_vm) for SiglusEngine games and the game_fb_* frame
# API the bridge drives RealLive, AVG32 and UK2 games through, so the engines share one copy of the
# common code. Set SKIP_RFVP=1 to rebuild only libsiglus.so.
# On Android neither library embeds fonts (MS Gothic/Mincho, ~34 MiB): both map the device's
# Noto CJK JP from /system/fonts instead. Desktop builds of the same sources are unchanged.
# Upstream sources are checked out into $WORK (outside this repository); only the stripped
# Android libraries are copied into engine/src/main/jniLibs/arm64-v8a. No source of the other
# platforms (desktop, iOS, consoles, wasm ...) enters the repository or the APK.
#
# Needs: git, rustup (target aarch64-linux-android), cargo-ndk, Android NDK.
#   ANDROID_NDK_HOME=~/Library/Android/sdk/ndk/27.0.12077973 tools/build_vn_engines.sh [work-dir]
set -euo pipefail

SIGLUS_RS_URL="https://github.com/xmoezzz/siglus_rs.git"
SIGLUS_RS_REV="d34d98021bec19ce4c9fa533df507f37079454bd"
RFVP_URL="https://github.com/xmoezzz/rfvp.git"
RFVP_REV="fa53713017da3efb936404c82bc673367b9b608b"

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="${1:-${REPO}/../_deps}"
OUT="${WORK}/out"
JNI="${REPO}/engine/src/main/jniLibs/arm64-v8a"
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to an Android NDK}"
STRIP="$(ls -d "${ANDROID_NDK_HOME}"/toolchains/llvm/prebuilt/*/bin | head -n 1)/llvm-strip"
export CARGO_NDK_PLATFORM="${CARGO_NDK_PLATFORM:-28}"

checkout() {  # url rev dir
  if [[ ! -d "$3/.git" ]]; then git clone "$1" "$3"; fi
  git -C "$3" fetch --depth 1 origin "$2" 2>/dev/null || git -C "$3" fetch origin
  git -C "$3" checkout --force "$2"
  git -C "$3" clean -fdq
}

mkdir -p "${WORK}" "${OUT}"
rustup target add aarch64-linux-android >/dev/null

checkout "${SIGLUS_RS_URL}" "${SIGLUS_RS_REV}" "${WORK}/siglus_rs"
git -C "${WORK}/siglus_rs" apply "${REPO}/tools/patches/siglus_rs-localized-scene.patch"
git -C "${WORK}/siglus_rs" apply "${REPO}/tools/patches/siglus_rs-android-system-font.patch"
(cd "${WORK}/siglus_rs" && cargo ndk -t arm64-v8a -o "${OUT}/siglus" build --release -p game_launcher --lib)
"${STRIP}" --strip-unneeded -o "${JNI}/libsiglus.so" "${OUT}/siglus/arm64-v8a/libgame_launcher.so"

if [[ "${SKIP_RFVP:-0}" == 1 ]]; then shasum -a 256 "${JNI}/libsiglus.so"; exit 0; fi

checkout "${RFVP_URL}" "${RFVP_REV}" "${WORK}/rfvp"
git -C "${WORK}/rfvp" apply "${REPO}/tools/patches/rfvp-android-system-font.patch"
# rfvp has no release profile of its own: thin LTO drops code the Android ABI never reaches.
(cd "${WORK}/rfvp" && CARGO_PROFILE_RELEASE_LTO=thin CARGO_PROFILE_RELEASE_CODEGEN_UNITS=1 \
  cargo ndk -t arm64-v8a -o "${OUT}/rfvp" build --release -p rfvp --lib)
"${STRIP}" --strip-unneeded -o "${JNI}/librfvp.so" "${OUT}/rfvp/arm64-v8a/librfvp.so"

shasum -a 256 "${JNI}/libsiglus.so" "${JNI}/librfvp.so"
