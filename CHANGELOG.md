# Changelog

All notable changes to TritonTerm are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Fixed

- Hide the terminal menu during initial setup.

## [1.2.0]

### Added

- Check for and install official TritonTerm updates from **Menu → Updates**.
- Mount Android shared storage at `~/Shared` and expose its public folders as XDG user directories.
- Copy files and folders from elio to the Android clipboard.
- Open files in Android apps from elio’s **Open With** menu.
- Add a Fish launcher workaround for Codex on Android.
- Open web links from terminal output. Hold Shift to open links when a terminal app captures clicks.
- Scroll horizontally in terminal apps that capture mouse input.

### Changed

- chroot-ng is now the default for Arch sessions. PRoot remains available in `tritonterm.conf`.
- Terminal notifications use a muted gold accent.

### Fixed

- Testing build notifications show **TritonTerm Testing**.
- elio copies file names and paths to the Android clipboard over OSC 52.
- Ctrl+V and the long-press Paste action can paste copied items in elio.
- Terminal rendering and text selection include fixes from Termux 0.118.3.
- Runtime diagnostics show clearer logs and avoid duplicate exit reports.
- Allow updates from earlier production releases.
- The config editor keeps more context below the caret as the keyboard opens.

## [1.1.0]

### Added

- Added Kitty graphics, including ordinary images, Unicode placeholders, relative placements, and animation. Placeholders follow the terminal cells through redraws, scrollback, and font zoom.
- Added Fastfetch to the Arch image with the TritonTerm trident logo, phone and Arch details, and color-coded RAM and storage usage.
- Added `elio`’s Fish integration to the Arch image, so the shell can follow directory changes made in `elio`.
- Added Kitty-style cursor settings to `tritonterm.conf`, including shape, blink interval, cursor colors, and beam and underline thickness. Thickness scales with terminal zoom. The default beam thickness is 3.5 px at the 32 px reference font size.
- Added experimental chroot-ng support for Arch Linux ARM. Set `arch_runtime chroot-ng` in `tritonterm.conf` to try it. PRoot remains the default.
- Added opt-in profiling for PRoot and chroot-ng, including a helper for collecting runtime profiles on Android.
- Added separate signed stable and development APK builds. Local development builds reuse a signing key so they can update in place.

### Changed

- Running `elio` from TritonTerm’s Fish shell enables image previews and preserves any installed `elio` shell integration.
- Fish now renders the Starship prompt in the background so the shell can accept input while it loads.
- Improved terminal scrolling, fling behavior, input responsiveness, and redraw performance.
- Reduced guest filesystem overhead in PRoot and chroot-ng and improved executable loading in chroot-ng.
- Expanded passwordless `sudo` for the `triton` account to cover general administration inside Arch. Existing installs receive the update if they still use the original TritonTerm policy.
- Tightened spacing in the terminal toolbar.

### Fixed

- Fixed app updates sending users with an existing Arch installation back through setup when the bundled image version changes.
- Fixed Ctrl shortcuts on the built-in, Android, and physical keyboards. In Fish, Ctrl+Left/Right moves by word, and Ctrl+Backspace and Ctrl+Delete delete by word. Ctrl modifiers now reach terminal programs on navigation keys and Tab, and Ctrl+letter shortcuts work on physical keyboards.
- Fixed Shift+Enter and Alt+Enter to insert a newline in the Fish prompt without running the command.
- Fixed Escape sending Ctrl+C in `elio` when an existing Fish function prevented its app-specific key bindings from activating.
- Running Arch shells now pick up DNS changes when switching networks or connecting to or disconnecting from a VPN, with either runtime.
- Fixed **Copy all** using stale terminal text. The action is now available directly in the selection toolbar and copies the current screen and retained scrollback from the active session.
- Fixed the config editor scrolling the caret out of view when the Android keyboard opens.
- Fixed an unreliable pacman lock warning that could report a lock when package management was available.
- Fixed the Arch login shell's default file permissions and enabled global npm installs under `~/.local` when no npm prefix or user config is set.

## [1.0.0] - 2026-11-15

### Added

- Added a full-screen Android terminal with a scrollback buffer, text selection, clipboard copy and paste, pinch-to-zoom, and configurable font family and size.
- Added a touch keyboard with terminal keys, held Ctrl/Alt/Shift modifiers, a symbol layer, and support for Android's system keyboard and its terminal shortcut row.
- Added a `tritonterm.conf` editor with syntax highlighting and Kitty-style key maps, including conditional bindings for `elio` and terminal editors.
- Added a private Arch Linux ARM environment launched through Android-compatible PRoot, with signed image verification, resumable setup, and a preconfigured unprivileged `triton` account.
- Added a developer environment with Fish, Rustup and Cargo, Paru, `bat`, TCP fakeroot, and `elio` with its supplied theme; Starship is configured with TritonTerm's warm prompt colors.
- Added PRoot support for guest file ownership and permissions, Android-compatible pacman settings, device-local pacman signing keys, and the phone's locale, timezone, and Tailscale DNS.
- Added a foreground notification for active terminal and setup sessions, session recovery across activity recreation, and a shell exit screen with a start-new-shell action.
- Added a diagnostics screen with searchable and shareable logs, per-entry copy, setup and runtime checks, crash capture, executable and package-manager probes, and pacman signing-key repair.
- Added bundled terminal fonts and glyph routing for Nerd Font icons and box-drawing characters, plus a Triton trident launcher and notification icon.
- Added signed, version-pinned rootfs manifests and build workflows for reviewing and publishing Arch Linux ARM images and producing matching APKs.
