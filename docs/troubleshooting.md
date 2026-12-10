# Troubleshooting TritonTerm

## Setup and shell failures

1. Open **Logs** to see download, verification, extraction, keyring, and shell startup events. Note the last visible stage and any error on the setup screen.
2. Tap **Share log file** after the operation finishes. Use the copy controls in Logs if you only need specific entries. Review the log for local paths and setup output before sharing it.
3. If setup reports an incomplete Arch installation, export Logs before clearing storage or deleting anything. TritonTerm keeps the verified image after a failed setup so it can be reused. Uninstalling removes the app's private Arch files.

## Runtime probes

In **Logs**, expand **Troubleshooting tools** and tap **Run runtime checks**. This checks whether the bundled PRoot executable can launch Android's shell, whether the Android linker is accessible with `/system` and `/apex` bound, and whether `pr-cli --help` runs directly. The checks use temporary files and preserve your Arch environment and downloaded image.

Use **Executable access** to diagnose file mode and execution failures. Use **Package manager** to check fakeroot, keyring files, and DNS.

## Clipboard checks on a phone

In elio, **Copy to clipboard** can send names and paths to the Android clipboard.
Choose **Item** in that menu to copy selected regular files and folders as
read-only Android documents. Open the destination folder in Android Files and
choose **Paste**, or open it in elio and press **Ctrl+V** or use **Paste** in the
terminal’s long-press menu.
The selection can contain up to 256 MiB and 4,096 entries. Android apps
that accept document clips can paste the selection.

1. Print multiline text with Unicode using `printf 'clipboard-one\nclipboard-two\n雪 🌊\n'`. Long-press the output, adjust the selection, and copy it into another app. Paste multiline text back into TritonTerm and check the line breaks and characters.
2. Run `printf '\e[?2004h'; cat`. Paste multiple lines and check that the guest receives a single bracketed paste. Press **Ctrl+D** to leave `cat`, then run `printf '\e[?2004l'`.
3. Use **Copy all** twice with new output between copies. Confirm it includes scrollback and the new line. Clear history with `printf '\e[3J\e[2J\e[Hfresh-content\n'`, then check that copying omits the cleared output. Open a replacement shell and check that **Copy all** uses its transcript.
4. Check **Ctrl+C** with text selected and **Ctrl+V** with text on the clipboard, using the built-in and physical keyboards. Run `sleep 30` and confirm **Ctrl+C** interrupts it when there’s no selection.

## Switch Arch runtimes

Interactive Arch sessions default to chroot-ng. Older configs may already contain `arch_runtime proot`.
In **Menu → tritonterm.conf**, comment out that line to use the app default, or set `arch_runtime chroot-ng` to select it explicitly.
To use PRoot, set `arch_runtime proot`. Force-stop and reopen TritonTerm after changing the setting.
Both runtimes use the same installed Arch environment. Initial setup uses PRoot.

On an APK with profiling support, run `fish /tmp/tritonterm-profile.fish` inside Arch to collect timings. See the [profiling notes](performance-investigations/chroot-ng-profiling.md) and [backend experiments](performance-investigations/testing-chroot-ng.md) for reproduction commands, counter definitions, and historical results.
