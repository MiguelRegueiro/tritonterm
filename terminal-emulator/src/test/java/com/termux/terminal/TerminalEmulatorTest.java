package com.termux.terminal;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TerminalEmulatorTest {

    @Test
    public void horizontalMouseWheelReportsDirectionAndPointerCell() {
        RecordingOutput output = new RecordingOutput();
        TerminalEmulator emulator = new TerminalEmulator(output, 80, 24, 100, null);
        append(emulator, "\033[?1000h\033[?1006h");

        emulator.sendMouseEvent(TerminalEmulator.MOUSE_WHEELLEFT_BUTTON, 45, 5, true);
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_WHEELRIGHT_BUTTON, 45, 5, true);

        assertEquals("\033[<66;45;5M\033[<67;45;5M", output.written.toString());
    }

    @Test
    public void detectsPrintedUrlsAcrossSoftWrapsInScrollback() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 16, 2, 100, null);
        String url = "https://example.org/a(b)";
        append(emulator, "界 (" + url + ").\r\nnext");

        assertEquals(url, emulator.getLinkAt(5, -1));
        assertEquals(url, emulator.getLinkAt(3, 0));
        assertNull(emulator.getLinkAt(12, 0));
        assertNull(emulator.getLinkAt(0, 1));
    }

    @Test
    public void osc8LinksFollowWideCellsThroughInsertReflowAndOverwrite() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, null);
        String url = "https://example.org/path;detail";
        append(emulator, "\033]8;id=page;" + url + "\033\\界page\033]8;;\007 text");

        assertEquals(url, emulator.getLinkAt(0, 0));
        assertEquals(url, emulator.getLinkAt(1, 0));
        assertNull(emulator.getLinkAt(6, 0));
        append(emulator, "\r\033[@");
        assertNull(emulator.getLinkAt(0, 0));
        assertEquals(url, emulator.getLinkAt(2, 0));
        append(emulator, "\033[1;12H");
        emulator.resize(9, 5);
        assertEquals(url, emulator.getLinkAt(2, 0));
        append(emulator, "\033[1;3Hx");
        assertNull(emulator.getLinkAt(1, 0));
        assertNull(emulator.getLinkAt(2, 0));
        assertEquals(url, emulator.getLinkAt(3, 0));
        append(emulator, "\033[2J");
        assertNull(emulator.getLinkAt(3, 0));
    }

    @Test
    public void osc8OnlyOpensWebTargetsAndTakesPrecedenceOverPrintedUrls() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 48, 3, 100, null);
        append(emulator, "\033]8;;intent://example.org\007unavailable\033]8;;\007\r\n");
        append(emulator, "\033]8;;https://example.org/actual\007https://example.org/label\033]8;;\007");

        assertNull(emulator.getLinkAt(0, 0));
        assertEquals("https://example.org/actual", emulator.getLinkAt(8, 1));
        assertNull(emulator.getLinkAt(26, 1));
    }

    @Test
    public void elioMarkdownPreviewOpensTheVisibleDestinationFromItsLabel() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 62, 5, 100, null);
        append(emulator, "\033]1337;SetUserVar=elio=MQ==\007\033[?1049h");
        append(emulator, "open \033[1;4;36mThe example\033[22;24;39m \033[4;36m(https://example.org/a(b))\033[0m now");

        assertEquals("https://example.org/a(b)", emulator.getLinkAt(7, 0));
        assertEquals("https://example.org/a(b)", emulator.getLinkAt(23, 0));
        assertNull(emulator.getLinkAt(2, 0));
        assertNull(emulator.getLinkAt(16, 0));
    }

    @Test
    public void elioMarkdownPreviewDoesNotOpenClippedOrHiddenDestinations() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 62, 5, 100, null);
        append(emulator, "\033]1337;SetUserVar=elio=MQ==\007\033[?1049h");
        append(emulator, "\033[1;4;36mClipped\033[22;24;39m \033[4;36m(https://example.org/a(b)\033[0m │\r\n");
        append(emulator, "\033[1;4;36mHidden\033[0m │");

        assertNull(emulator.getLinkAt(1, 0));
        assertNull(emulator.getLinkAt(15, 0));
        assertNull(emulator.getLinkAt(1, 1));
    }

    @Test
    public void synchronizedUpdateModeCanSpanOutputChunksAndEndsOnReset() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, null);

        append(emulator, "\u001b[?20");
        assertFalse(emulator.isSynchronizedUpdateInProgress());

        append(emulator, "26hframe contents");
        assertTrue(emulator.isSynchronizedUpdateInProgress());

        append(emulator, "\u001b[?2026l");
        assertFalse(emulator.isSynchronizedUpdateInProgress());
    }

    @Test
    public void terminalResetEndsSynchronizedUpdateMode() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, null);
        append(emulator, "\u001b[?2026hunfinished frame");

        assertTrue(emulator.isSynchronizedUpdateInProgress());
        emulator.reset();
        assertFalse(emulator.isSynchronizedUpdateInProgress());
    }

    @Test
    public void attachingViewClientPreservesShellCursorShape() {
        TerminalSessionClient client = new RecordingClient();
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, client);

        // Fish selects its insert-mode beam during shell startup, before the view attaches.
        append(emulator, "\u001b[6 q");
        assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, emulator.getCursorStyle());

        emulator.updateTerminalSessionClient(client);

        assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, emulator.getCursorStyle());
    }

    @Test
    public void selectionCanPreserveSoftWraps() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 4, 2, 100, null);
        append(emulator, "ABCDE");

        assertEquals("ABCDE", emulator.getScreen().getSelectedText(0, 0, 0, 1, true));
        assertEquals("ABCD\nE", emulator.getScreen().getSelectedText(0, 0, 0, 1, false));
    }

    @Test
    public void unicode15EmojiHasDoubleWidth() {
        assertEquals(2, WcWidth.width(0x1FAE8));
    }

    @Test
    public void combiningMarksAreBoundedWithinEachCell() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, null);
        append(emulator, "e" + "\u0301".repeat(18) + "x");

        assertEquals(2, emulator.getCursorCol());
        assertEquals("e" + "\u0301".repeat(15) + "x",
            emulator.getScreen().getSelectedText(0, 0, 1, 0));
    }

    @Test
    public void omittedRenditionParameterResetsEarlierColors() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 20, 5, 100, null);
        append(emulator, "\u001b[31mA\u001b[;1mB");

        assertEquals(1, TextStyle.decodeForeColor(emulator.getScreen().getStyleAt(0, 0)));
        long style = emulator.getScreen().getStyleAt(0, 1);
        assertEquals(TextStyle.COLOR_INDEX_FOREGROUND, TextStyle.decodeForeColor(style));
        assertEquals(TextStyle.CHARACTER_ATTRIBUTE_BOLD, TextStyle.decodeEffect(style));
    }

    @Test
    public void horizontalMarginScrollKeepsTheBlankRowBackground() {
        TerminalEmulator emulator = new TerminalEmulator(new RecordingOutput(), 6, 3, 100, null);
        append(emulator, "\u001b[?69h\u001b[2;4s\u001b[3;2H\u001b[44m\n");

        assertEquals(4, TextStyle.decodeBackColor(emulator.getScreen().getStyleAt(2, 1)));
        assertEquals(TextStyle.COLOR_INDEX_BACKGROUND, TextStyle.decodeBackColor(emulator.getScreen().getStyleAt(2, 0)));
    }

    @Test
    public void terminalContinuesAfterMalformedTermcapName() {
        RecordingOutput output = new RecordingOutput();
        TerminalEmulator emulator = new TerminalEmulator(output, 20, 5, 100, null);
        append(emulator, "\u001bP+qzz;544e\u001b\\still running");

        assertEquals("\u001bP1+r544e=787465726D\u001b\\", output.written.toString());
        assertEquals("still running", emulator.getScreen().getSelectedText(0, 0, 12, 0));
    }

    private static void append(TerminalEmulator emulator, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
    }

    private static final class RecordingOutput extends TerminalOutput {
        private final StringBuilder written = new StringBuilder();

        @Override
        public void write(byte[] data, int offset, int count) {
            written.append(new String(data, offset, count, StandardCharsets.UTF_8));
        }

        @Override
        public void titleChanged(String oldTitle, String newTitle) {}

        @Override
        public void onCopyTextToClipboard(String text) {}

        @Override
        public void onPasteTextFromClipboard() {}

        @Override
        public void onBell() {}

        @Override
        public void onColorsChanged() {}
    }

    private static final class RecordingClient implements TerminalSessionClient {
        @Override public void onTextChanged(TerminalSession session) {}
        @Override public void onTitleChanged(TerminalSession session) {}
        @Override public void onSessionFinished(TerminalSession session) {}
        @Override public void onCopyTextToClipboard(TerminalSession session, String text) {}
        @Override public void onPasteTextFromClipboard(TerminalSession session) {}
        @Override public void onBell(TerminalSession session) {}
        @Override public void onColorsChanged(TerminalSession session) {}
        @Override public void onTerminalCursorStateChange(boolean state) {}
        @Override public Integer getTerminalCursorStyle() { return TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK; }
        @Override public void logError(String tag, String message) {}
        @Override public void logWarn(String tag, String message) {}
        @Override public void logInfo(String tag, String message) {}
        @Override public void logDebug(String tag, String message) {}
        @Override public void logVerbose(String tag, String message) {}
        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
        @Override public void logStackTrace(String tag, Exception e) {}
    }
}
