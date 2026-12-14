<h1 align="left"><img src="assets/branding/tritonterm-android-icon.png" height="70" alt="TritonTerm icon" align="absmiddle" /> TritonTerm</h1>

Batteries-included terminal for Android.

## Features

**Keyboard.** Use TritonTerm’s built-in keyboard with keys like Esc, Ctrl, and arrows, or use your Android keyboard with two extra rows of keys.

**Kitty graphics.** Display images in the terminal, with support for Unicode placeholders and animation.

**Arch Linux ARM.** Comes with Fish, Starship, Rustup, elio, Fastfetch, and Paru preinstalled and preconfigured.

## Install

Requires Android 9 or later. The Arch environment requires an ARM64 device and several gigabytes of free storage.

1. Download and install the [latest TritonTerm APK](https://github.com/MiguelRegueiro/tritonterm/releases/latest/download/tritonterm.apk).
2. Open TritonTerm and choose **Install Arch Linux ARM**.
3. Keep the app open while it downloads, verifies, and installs the Linux image.

The Arch environment is stored in app-private data. App updates preserve it. Uninstalling TritonTerm removes it.

See the [changelog](CHANGELOG.md) for what changed in each release.

## Build Testing APK

**Requirements**

- Android SDK Platform 36 and Build Tools
- JDK 17
- `flock` and `unzip`
- `curl` if Gradle needs to be downloaded

```sh
./scripts/build-testing-apk.sh
```

The script runs the unit tests and writes `dist/tritonterm-testing-<image-version>-<build-number>.apk`. TritonTerm Testing installs alongside the official app with its own Arch environment.

See [Building and signing APKs](docs/building-and-signing-apks.md) for phone testing and release builds.

## License

TritonTerm’s Android app is licensed under [GPL-3.0-only](LICENSE). Third-party components and Arch Linux ARM packages retain their own licenses. See the [third-party notice](app/src/main/assets/licenses/runtime/NOTICE.txt).
