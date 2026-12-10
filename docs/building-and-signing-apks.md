# Building and signing APKs

## TritonTerm Testing

Use the [build requirements](../README.md#build-testing-apk) and run this command from the repo root:

```sh
./scripts/build-testing-apk.sh
```

The script installs Gradle if needed, runs the app unit tests, and verifies the APK signature and native libraries. It writes `dist/tritonterm-testing-<image-version>-<build-number>.apk`. The build number counts builds on that machine. Android shows **TritonTerm Testing** with a blue launcher icon. Its package ID is `com.tritonterm.android.testing`, so it installs alongside the official app with separate settings and Arch data.

### Signing and updates

The script creates a signing key at `~/.config/tritonterm/testing.jks` and reuses it on later builds. `XDG_CONFIG_HOME` changes the default state directory. Keep the keystore private and back it up. To update the same Testing install from another machine, copy the same keystore there privately and build with an up-to-date system clock. The script uses the clock and a local counter to make version codes increase. Use `TRITONTERM_ANDROID_VERSION_CODE` if you need to supply a higher code manually.

Install Testing APKs you built yourself or received from a developer you trust. Existing local APKs built with the older `com.tritonterm.android` ID keep their existing data. The first install of Testing creates a fresh environment. Back up files from the older app before uninstalling it.

The Testing app checks a separate GitHub prerelease tagged `testing-latest`; no Testing release needs to exist for the app to work. When a Testing release is eventually published, attach exactly one APK named `tritonterm-testing-<version-name>-<version-code>.apk`, using the actual Android version name and numeric version code from that APK. Replace the prerelease asset when publishing a newer build. The updater uses the version code to find newer builds and verifies the APK's version, package ID, and signing certificate against the installed Testing app before offering installation. Builds signed with another Testing key cannot update it. The stable app continues to check stable releases only.

For a custom Testing key, set `TRITONTERM_TESTING_KEYSTORE`, `TRITONTERM_TESTING_STORE_PASSWORD`, `TRITONTERM_TESTING_KEY_ALIAS`, and `TRITONTERM_TESTING_KEY_PASSWORD`. Use a key dedicated to Testing.

### Image selection

The script pins an Arch image release candidate. To test a different one, set `TRITONTERM_ARCH_ROOTFS_VERSION`, `TRITONTERM_ARCH_ROOTFS_RELEASE_TAG`, and `TRITONTERM_ARCH_ROOTFS_RELEASE_BASE_URL`. Store overrides in `~/.config/tritonterm/testing.env` or select a file with `TRITONTERM_TESTING_CONFIG`. The script sources this file as shell code and requires a regular file owned by you with mode `600`.

## Official releases

The [Android APK workflow](../.github/workflows/android-apk.yml) publishes stable `vMAJOR.MINOR.PATCH` tags that point to commits on `main` and have a matching changelog entry. It selects a stable signed Arch image, runs the checks, and publishes one APK as `tritonterm.apk` with the package ID `com.tritonterm.android`.

For a local release build, [the release build script](../scripts/release/build-release-apk.sh) takes the exact image pin, release tag, version code, and protected Android keystore credentials through environment variables. It verifies the signature and the packaged native libraries. Keep the Android signing key separate from the key used to sign the Arch image. See [Arch image builds](arch-setup-and-image-builds.md#build-and-artifact-authentication).
