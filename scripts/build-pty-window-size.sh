#!/usr/bin/env bash
set -euo pipefail

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ndk="${ANDROID_NDK_HOME:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_NDK_HOME}/ndk/27.1.12297006}"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
module="$project_root/terminal-emulator/src/main"

for abi in arm64-v8a armeabi-v7a x86 x86_64; do
    case "$abi" in
        arm64-v8a) target=aarch64-linux-android ;;
        armeabi-v7a) target=armv7a-linux-androideabi ;;
        x86) target=i686-linux-android ;;
        x86_64) target=x86_64-linux-android ;;
    esac
    "$toolchain/clang" --target="${target}28" -O2 -Wall -Wextra -Werror -fPIC -shared \
        -Wl,-soname,libtritonterm-pty.so -Wl,-z,max-page-size=16384 -Wl,--strip-all \
        "$module/c/pty-window-size.c" -o "$module/jniLibs/$abi/libtritonterm-pty.so"
done
