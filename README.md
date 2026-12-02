<h1 align="left"><img src="assets/branding/triton-trident.png" height="70" alt="TritonTerm trident" align="absmiddle" />&nbsp; TritonTerm</h1>

Batteries-included terminal for Android.

## Features

**Keyboard.** Use TritonTerm’s built-in keyboard with keys like Esc, Ctrl, and arrows, or use your Android keyboard with two extra rows of keys.

**Kitty graphics.** Display images in the terminal, with support for Unicode placeholders and animation.

**Arch Linux ARM.** Comes with Fish, Starship, Rustup, elio, Fastfetch, and Paru preinstalled and preconfigured.

## Install

1. Download and install the [latest TritonTerm APK](https://github.com/MiguelRegueiro/tritonterm/releases/latest/download/tritonterm.apk).
2. Open TritonTerm and choose **Install Arch**.
3. Keep the app open while it downloads and verifies the Linux image. The first install needs several gigabytes of free storage.

The Arch environment is stored in app-private data. App updates preserve it. Uninstalling TritonTerm removes it.

See the [changelog](CHANGELOG.md) for what changed in each release.

## Build

**Requirements**

- Android SDK Platform 36
- JDK 17
- Bash and `unzip`
- `curl` when the script needs to download Gradle

```sh
./scripts/build-apk.sh
```

The script runs the unit tests and writes the debug APK to `dist/tritonterm-debug.apk`.

## License

TritonTerm’s Android app is licensed under [GPL-3.0-only](LICENSE). Third-party components and Arch Linux ARM packages retain their own licenses. See the [third-party notice](app/src/main/assets/licenses/runtime/NOTICE.txt).
