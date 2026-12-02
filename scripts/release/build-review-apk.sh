#!/usr/bin/env bash
set -Eeuo pipefail

: "${TRITONTERM_ARCH_ROOTFS_VERSION:?Set the immutable rootfs version that appears in its signed manifest}"
: "${TRITONTERM_ARCH_ROOTFS_RELEASE_TAG:?Set the GitHub Release tag containing the pinned rootfs assets}"
: "${TRITONTERM_ARCH_ROOTFS_RELEASE_BASE_URL:?Set the full HTTPS GitHub Release asset base URL}"

[[ "$TRITONTERM_ARCH_ROOTFS_VERSION" =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]] || {
    printf 'Invalid rootfs version.\n' >&2
    exit 2
}
[[ "$TRITONTERM_ARCH_ROOTFS_RELEASE_TAG" =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$ ]] || {
    printf 'Invalid release tag.\n' >&2
    exit 2
}
[[ "$TRITONTERM_ARCH_ROOTFS_RELEASE_BASE_URL" == https://*"/$TRITONTERM_ARCH_ROOTFS_RELEASE_TAG" ]] || {
    printf 'Release base URL must be HTTPS and end in /%s.\n' "$TRITONTERM_ARCH_ROOTFS_RELEASE_TAG" >&2
    exit 2
}

project_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
"$project_root/scripts/apk-build-steps/prepare-gradle.sh" :app:testDebugUnitTest :app:assembleDebug

apk="$project_root/app/build/outputs/apk/debug/app-debug.apk"
[[ -s "$apk" ]] || { printf 'Gradle did not produce the debug review APK.\n' >&2; exit 1; }
"$project_root/scripts/apk-build-steps/verify-apk-libraries.sh" "$apk"
dist_apk="$project_root/dist/tritonterm-debug.apk"
mkdir -p "$(dirname "$dist_apk")"
cp "$apk" "$dist_apk"
printf 'Debug review APK ready: %s\n' "$dist_apk"
