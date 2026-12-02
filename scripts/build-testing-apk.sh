#!/usr/bin/env bash
set -Eeuo pipefail

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
local_config="${TRITONTERM_TESTING_CONFIG:-${XDG_CONFIG_HOME:-$HOME/.config}/tritonterm/testing.env}"
if [[ -e "$local_config" ]]; then
    [[ -f "$local_config" && ! -L "$local_config" && -O "$local_config" && "$(stat -c '%a' "$local_config")" == 600 ]] || {
        printf 'Local build config must be a regular file owned by you with mode 600: %s\n' "$local_config" >&2
        exit 2
    }
    set -a
    source "$local_config"
    set +a
fi

export TRITONTERM_ARCH_ROOTFS_VERSION="${TRITONTERM_ARCH_ROOTFS_VERSION:-2026.12.01.1}"
export TRITONTERM_ARCH_ROOTFS_RELEASE_TAG="${TRITONTERM_ARCH_ROOTFS_RELEASE_TAG:-arch-rootfs-2026.12.01.1-rc.58}"
export TRITONTERM_ARCH_ROOTFS_RELEASE_BASE_URL="${TRITONTERM_ARCH_ROOTFS_RELEASE_BASE_URL:-https://github.com/MiguelRegueiro/tritonterm-linux-images/releases/download/$TRITONTERM_ARCH_ROOTFS_RELEASE_TAG}"

java_major=""
if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
    java_major="$("$JAVA_HOME/bin/java" -version 2>&1 | sed -n '1s/.*version "\([0-9]*\).*/\1/p')"
fi
if [[ -z "$java_major" || "$java_major" -gt 23 ]]; then
    for candidate in /usr/lib/jvm/java-17-temurin-jdk /usr/lib/jvm/java-17-openjdk "$HOME/.jdks/temurin-17"; do
        if [[ -x "$candidate/bin/java" ]]; then
            export JAVA_HOME="$candidate"
            break
        fi
    done
fi
if [[ -n "${JAVA_HOME:-}" ]]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

state_dir="${XDG_CONFIG_HOME:-$HOME/.config}/tritonterm"
umask 077
mkdir -p "$state_dir"
exec 9>"$state_dir/testing-build.lock"
flock 9

if [[ -z "${TRITONTERM_TESTING_KEYSTORE:-}" ]]; then
    export TRITONTERM_TESTING_KEYSTORE="$state_dir/testing.jks"
    export TRITONTERM_TESTING_STORE_PASSWORD=android
    export TRITONTERM_TESTING_KEY_ALIAS=tritonterm-testing
    export TRITONTERM_TESTING_KEY_PASSWORD=android
    if [[ ! -e "$TRITONTERM_TESTING_KEYSTORE" ]]; then
        keytool -genkeypair -noprompt -storetype PKCS12 \
            -keystore "$TRITONTERM_TESTING_KEYSTORE" \
            -storepass:env TRITONTERM_TESTING_STORE_PASSWORD \
            -keypass:env TRITONTERM_TESTING_KEY_PASSWORD \
            -alias "$TRITONTERM_TESTING_KEY_ALIAS" -keyalg RSA -keysize 3072 \
            -validity 10000 -dname 'CN=TritonTerm Testing'
        chmod 600 "$TRITONTERM_TESTING_KEYSTORE"
        printf 'Created persistent Testing key: %s\n' "$TRITONTERM_TESTING_KEYSTORE"
    fi
fi

if [[ "$TRITONTERM_ARCH_ROOTFS_RELEASE_TAG" != *-rc.* ]]; then
    printf 'Testing APKs must pin an Arch image release candidate.\n' >&2
    exit 2
fi

counter="$state_dir/testing-version-code"
last_code=0
if [[ -f "$counter" ]]; then
    last_code="$(<"$counter")"
fi
[[ "$last_code" =~ ^(0|[1-9][0-9]{0,8})$ ]] || {
    printf 'Invalid Testing version code in %s.\n' "$counter" >&2
    exit 2
}
# Seconds since 2024-01-01 UTC order builds across machines with synchronized clocks.
clock_code=$(( $(date +%s) - 1704067200 ))
next_code=$(( clock_code > last_code ? clock_code : last_code + 1 ))
export TRITONTERM_ANDROID_VERSION_CODE="${TRITONTERM_ANDROID_VERSION_CODE:-$next_code}"
if [[ ! "$TRITONTERM_ANDROID_VERSION_CODE" =~ ^[1-9][0-9]{0,8}$ ]] ||
   (( TRITONTERM_ANDROID_VERSION_CODE <= last_code )); then
    printf 'Testing version code must be a positive integer above %s, with at most nine digits.\n' "$last_code" >&2
    exit 2
fi

build_number_file="$state_dir/testing-build-number"
last_build=0
if [[ -f "$build_number_file" ]]; then
    last_build="$(<"$build_number_file")"
fi
[[ "$last_build" =~ ^(0|[1-9][0-9]{0,8})$ ]] || {
    printf 'Invalid Testing build number in %s.\n' "$build_number_file" >&2
    exit 2
}
build_number=$((last_build + 1))
while [[ -e "$project_root/dist/tritonterm-testing-$TRITONTERM_ARCH_ROOTFS_VERSION-$build_number.apk" ]]; do
    build_number=$((build_number + 1))
done

printf '%s\n' "$TRITONTERM_ANDROID_VERSION_CODE" > "$counter.tmp"
mv -f -- "$counter.tmp" "$counter"
printf '%s\n' "$build_number" > "$build_number_file.tmp"
mv -f -- "$build_number_file.tmp" "$build_number_file"
export TRITONTERM_ANDROID_VERSION_NAME="$TRITONTERM_ARCH_ROOTFS_VERSION-$build_number"
"$project_root/scripts/apk-build-steps/prepare-gradle.sh" :app:testDebugUnitTest
exec "$project_root/scripts/apk-build-steps/assemble-and-sign.sh" --testing
