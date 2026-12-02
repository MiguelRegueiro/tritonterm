# Native binaries and licenses

## PRoot runtime

Interactive sessions enable conservative I/O syscall passthrough through
`scripts/proot/patches/proot-fast-io.patch`. Filesystem, ownership, and process
translation retain their required stops; the Arch image and metadata format
are preserved.

The bundled executables are built from the pinned [`oonid/pr` source](../third_party/oonid-pr), not downloaded as release assets or copied from a temporary directory.

- Upstream base commit: `7029b1fe8fa84d64339cabe38f9c5be2ea2ae7ac`
- TritonTerm PRoot source: public upstream commit `7029b1fe8fa84d64339cabe38f9c5be2ea2ae7ac` plus the committed patch stack in `scripts/proot/patches/`
- Upstream base source URL: <https://github.com/oonid/pr/tree/7029b1fe8fa84d64339cabe38f9c5be2ea2ae7ac>
- CLI source: `third_party/oonid-pr/src/pr-cli/` (GPL-3.0-or-later)
- PRoot source: `third_party/oonid-pr/src/proot/` (GPL-2.0-or-later; upstream identifies the combined `libproot.so` build as GPL-3.0-or-later due to its talloc component)
- Loader source: `third_party/oonid-pr/src/proot/src/loader/` (GPL-2.0-or-later)
- Pinned build dependency: `vendor/samba` at `2f8dfde1210395175e726455bdb63a7b97245a72`, supplying talloc
- Build recipe: [`scripts/proot/build-proot-runtime.sh`](../scripts/proot/build-proot-runtime.sh) runs upstream `scripts/build.sh` for PRoot and builds the CLI with `cargo build --release --target aarch64-linux-android --locked` using upstream's path remapping.
- Build toolchain: NDK r27c (upstream verifies its archive SHA-256), Rust 1.98.0, and the committed Cargo lockfiles
- GPL-2.0-or-later, GPL-3.0-or-later, and LGPL-3.0-or-later license texts are included in `app/src/main/assets/licenses/runtime/`.

The exact corresponding GPL source is included in the public `tritonterm-android-pr-source` release archive. PRoot is pinned to the public upstream commit above; all TritonTerm changes, including guest SIGSEGV recording, extraction progress, and the Arch-only USERLAND account/filesystem metadata profile, are applied from committed patches in `scripts/proot/patches/`. The preservation flag is set only by TritonTerm's diagnostic installer process; upstream cleanup remains unchanged for other invocations. The Arch profile records archive UID/GID and mode in PRoot sidecars and launches the fixed `triton` passwd UID/GID at its home. PRoot applies those records to `stat`, `statx`, permission checks, and emulated setuid execution; it does not change Android process credentials. Its talloc dependency is pinned at `vendor/samba` commit `2f8dfde1210395175e726455bdb63a7b97245a72`. The source archive contains those exact trees, commit markers, upstream license files, local patches, and build recipe; the license texts are also bundled in the APK. Run `scripts/proot/build-proot-runtime.sh` from the extracted source archive with Rust 1.98.0 and NDK r27c, or initialize the submodules in the private checkout. The build wrapper applies tracked patches, builds the GPL binaries, copies them into TritonTerm's `jniLibs`, and verifies their hashes against [`bundled-arm64-binaries.sha256`](../scripts/proot/bundled-arm64-binaries.sha256).

For device diagnosis, the pinned `pr-cli` source also writes structured install, cache, cleanup, extraction, validation, and PRoot launch events to the path in `TRITONTERM_DIAGNOSTICS_FILE`. TritonTerm keeps the verified archive through extraction and feature checks so interrupted setup can retry, removes it after setup succeeds, and refuses to start a new install when an incomplete rootfs already exists. The packaged CLI hash in both manifests reflects this instrumentation build.

TritonTerm's `pr-cli` patch reports checksum progress for distributions that use SHA-256, interrupted-install cleanup counts, and compressed archive bytes read plus filesystem entries extracted through `APP_PREFIX/var/lib/pr/tritonterm-install-progress`. Android polls the file directly, so progress does not depend on terminal rendering or scrollback. The app checks the pinned Arch image against its signed manifest before handing the verified archive to pr-cli. The installer also fails if setting an entry's permissions fails, replacing an extra full-tree scan after extraction; permission errors are reported at the file that caused them.

For Arch guest sessions, the pinned `pr-cli` login patch forwards the Android-selected `LANG=C.UTF-8` and current `TZ` value after clearing the host environment. This preserves the working UTF-8 locale and lets each new session follow Android timezone changes.

## All native libraries packaged in the APK

There are 16 native libraries in the universal APK: three TritonTerm PRoot executables, the experimental ARM64 chroot-ng executable, and three Android libraries for each ABI. The TritonTerm PTY helper passes measured pixel dimensions to clients using the Linux window-size ioctl. AndroidX Graphics Path is resolved from its pinned Gradle coordinate. Termux's terminal emulator Java sources and `libtermux.so` are vendored from the documented upstream 0.118.0 revision so TritonTerm can apply its small, source-level session UI patch. [`apk-native-libraries.sha256`](../scripts/apk-build-steps/apk-native-libraries.sha256) records each library as extracted from the APK, and [`scripts/apk-build-steps/verify-apk-libraries.sh`](../scripts/apk-build-steps/verify-apk-libraries.sh) checks both the set and each hash after every APK build.

The app builds the local [terminal-view](../terminal-view) and
[terminal-emulator](../terminal-emulator) modules from source. They derive from
Termux 0.118.0, commit `6e2689f55295fa444be8ac8592c527c2c5ef3253`. Both modules
include TritonTerm changes. The Java session constructor can suppress the
upstream process-completion line while preserving the exit status and session
callback. TritonTerm uses this option for its shell recovery panel.
The per-ABI `libtermux.so` binaries come from the upstream terminal-emulator AAR.

See the [app license](../LICENSE), the [Termux license and exceptions](../terminal-emulator/LICENSE.md),
and the [bundled third-party notice](../app/src/main/assets/licenses/runtime/NOTICE.txt).
Bouncy Castle `bcpg-jdk18on` and `bcprov-jdk18on` 1.80.2 provide the OpenPGP
verifier. The runtime license assets include the Bouncy Castle License and
the Apache-2.0 notice for the modified BZIP2 component.

| Library | Upstream source / revision | Build or artifact | License |
| --- | --- | --- | --- |
| `libpr-cli.so` | `oonid/pr` commit `7029b1fe8fa84d64339cabe38f9c5be2ea2ae7ac` plus committed TritonTerm patch stack, `src/pr-cli/` | `scripts/proot/build-proot-runtime.sh`; Cargo locked build for `aarch64-linux-android` | GPL-3.0-or-later |
| `libproot.so` | Same pinned PRoot source and patch stack, `src/proot/` plus talloc from `vendor/samba` commit `2f8dfde1210395175e726455bdb63a7b97245a72` | `scripts/proot/build-proot-runtime.sh` → upstream `scripts/build.sh --arch=arm64`; NDK r27c | GPL-3.0-or-later (combined build; talloc source is LGPL-3.0-or-later) |
| `libproot-loader.so` | Same PRoot source snapshot, `src/proot/src/loader/` | Same NDK build recipe as `libproot.so` | GPL-2.0-or-later |
| `libtermux.so` | [`termux/termux-app`](https://github.com/termux/termux-app/tree/6e2689f55295fa444be8ac8592c527c2c5ef3253), commit `6e2689f55295fa444be8ac8592c527c2c5ef3253`, `terminal-emulator/src/main/jni/` | Unchanged per-ABI binaries from Gradle artifact `com.termux.termux-app:terminal-emulator:0.118.0`; AAR SHA-256 `fd0d262041b42713a5685625711a01f87d86c559eaa9cc663f82bc73520d08b5` | Apache-2.0 exception for this module |
| `libtritonterm-pty.so` | [TritonTerm PTY window-size helper](../terminal-emulator/src/main/c/pty-window-size.c) | [Build recipe](../terminal-emulator/src/main/c/build-pty-window-size.sh) using NDK r27b | TritonTerm terminal-emulator module |
| `libandroidx.graphics.path.so` | AndroidX [`frameworks/support`](https://android.googlesource.com/platform/frameworks/support/), `graphics/graphics-path/`, release snapshot commit `8a05a22af450d589ef911d772a001a49dcb05b71` | Google Maven artifact `androidx.graphics:graphics-path:1.0.1`; source task `:graphics:graphics-path:assembleRelease`; AAR SHA-256 `8ca4032b6d79b351f0b59ad4b580eddbb9423e1652f7c958830687f1eee2ec03` | Apache-2.0 |

## Arch image verification

The image workflow verifies the upstream Arch Linux ARM archive with the
Arch Linux ARM Build System signing key. The Android app verifies the
TritonTerm image manifest with its bundled Ed25519 public key and checks the
archive length and SHA-256 against that manifest. See the [image build and
signing process](arch-setup-and-image-builds.md#build-and-artifact-authentication).

## Android execution constraints

The runtime ELF files must exist in Android's extracted `nativeLibraryDir` because TritonTerm creates executable symlinks there to work around app-data `execve` restrictions. `packaging.jniLibs.useLegacyPackaging = true` makes AGP extract them, and the built merged manifest contains `extractNativeLibs="true"`. The app's minSdk changed from 26 to 28 to align with upstream PRoot's NDK `API_LEVEL=28` build. That's a conservative compatibility declaration; an API-28-targeted ELF alone does not prove API 26–27 are impossible, so supporting those versions would need separate symbol and device validation. This is independent of targetSdk 35.

The terminal renderer and input UI depend only on `TerminalBackend`. `ArchLinuxArmBootstrap.kt` handles download and signature verification; `ArchLinuxArmInstaller.kt` owns the explicit noninteractive `ProcessBuilder` install and keyring commands; `TerminalSessionController.kt` launches only the interactive Arch shell after setup succeeds.


## Optional local chroot-ng experiment

The optional backend additionally packages `libchroot-ng.so` from
`third_party/fake-chroot-ng`, Apache-2.0, with its pinned revision and local
metadata adapter. Build it with `scripts/chroot-ng/build-chroot-ng-runtime.sh`; selection,
tests and limits are documented in [chroot-ng troubleshooting](troubleshooting.md#experimental-chroot-ng-backend).
The existing PRoot engine remains present for setup and fallback.
