package com.termux.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TerminalOutput;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;

@RunWith(AndroidJUnit4.class)
public class TerminalKittyGraphicsTest {
    // Capture from kitten icat --unicode-placeholder --transfer-mode=stream --image-id=33554474.
    private static final String PLACEHOLDER = new String(Character.toChars(0x10eeee)) + "\u0305\u0305\u030e";
    private static final String PNG = "iVBORw0KGgoAAAANSUhEUgAAAAwAAAAMCAYAAABWdVznAAAAGElEQVR4nGP8z8Dwn4EEwESK4lENI0kDAKyFAhZar2BeAAAAAElFTkSuQmCC";
    private static final String PROTOTYPE = "\033_Ga=T,q=2,f=100,U=1,s=12,v=12,c=1,r=1,i=33554474;" + PNG + "\033\\";
    private static final String CELL = "\033[38:2:0:0:42m" + PLACEHOLDER + "\033[39m";

    @Test
    public void kittyPngPlaceholderFollowsTextRedrawScrollbackAndZoom() {
        TerminalEmulator emulator = emulator();
        TerminalRenderer normal = new TerminalRenderer(24, Typeface.MONOSPACE);
        append(emulator, PROTOTYPE);
        assertCell(Color.BLACK, normal, emulator, 0, 0, 0);
        append(emulator, CELL);
        assertCell(Color.RED, normal, emulator, 0, 0, 0);
        // Same virtual placement, rebuilt by the client at a new position.
        append(emulator, "\033[2J\033[2;3H" + CELL);
        assertCell(Color.BLACK, normal, emulator, 0, 0, 0);
        assertCell(Color.RED, normal, emulator, 0, 1, 2);
        append(emulator, "\033[4;1H\n\n");
        assertCell(Color.RED, normal, emulator, -1, 0, 2);
        TerminalRenderer zoomed = new TerminalRenderer(37, Typeface.MONOSPACE);
        emulator.resize(6, 4);
        assertCell(Color.RED, zoomed, emulator, -1, 0, 2);
    }

    @Test
    public void replaysKittenOutputForwardedByTmux() throws Exception {
        TerminalEmulator emulator = emulator();
        emulator.resize(20, 6);
        TerminalRenderer renderer = new TerminalRenderer(24, Typeface.MONOSPACE);
        // tmux with allow-passthrough and RGB, followed by refresh-client.
        try (InputStream capture = InstrumentationRegistry.getInstrumentation().getContext()
                .getAssets().open("kitty-tmux-redraw.ansi")) {
            byte[] buffer = new byte[17];
            for (int count; (count = capture.read(buffer)) != -1;) emulator.append(buffer, count);
        }
        append(emulator, "\033[?25l");
        assertCell(Color.RED, renderer, emulator, 0, 0, 0);
        append(emulator, "\033[?1049l");
        assertCell(Color.BLACK, renderer, emulator, 0, 0, 0);
    }

    @Test
    public void replaysElioJpegPreviewWithExplicitPlacementAndPanelColors() throws Exception {
        TerminalEmulator emulator = emulator();
        emulator.resize(50, 35);
        TerminalRenderer renderer = new TerminalRenderer(24, Typeface.MONOSPACE);
        // elio 1.15.0 converted a JPEG to PNG and placed it on a phone-sized grid.
        try (InputStream capture = InstrumentationRegistry.getInstrumentation().getContext()
                .getAssets().open("kitty-elio-preview.ansi")) {
            byte[] buffer = new byte[4096];
            for (int count; (count = capture.read(buffer)) != -1;) emulator.append(buffer, count);
        }
        assertCell(Color.rgb(249, 22, 38), renderer, emulator, 0, 25, 26);
    }

    @Test
    public void ordinaryPngRespectsZOrderAndDisplayErase() {
        TerminalEmulator emulator = emulator();
        TerminalRenderer renderer = new TerminalRenderer(24, Typeface.MONOSPACE);
        append(emulator, "\033_Ga=T,C=1,f=100,c=2,r=1,i=31,z=-1073741825;" + PNG + "\033\\");
        append(emulator, "\033[44m \033[0m\033[?25l");
        assertCell(Color.RED, renderer, emulator, 0, 0, 1);
        assertCell(emulator.mColors.mCurrentColors[4], renderer, emulator, 0, 0, 0);
        append(emulator, "\033[2J");
        assertCell(Color.BLACK, renderer, emulator, 0, 0, 1);
    }

    private static TerminalEmulator emulator() {
        TerminalEmulator emulator = new TerminalEmulator(new TerminalOutput() {
            @Override public void write(byte[] data, int offset, int count) {}
            @Override public void titleChanged(String oldTitle, String newTitle) {}
            @Override public void onCopyTextToClipboard(String text) {}
            @Override public void onPasteTextFromClipboard() {}
            @Override public void onBell() {}
            @Override public void onColorsChanged() {}
        }, 8, 4, 100, null);
        append(emulator, "\033[?25l");
        return emulator;
    }

    private static void assertCell(int color, TerminalRenderer renderer, TerminalEmulator emulator, int topRow, int row, int column) {
        float width = renderer.getFontWidth();
        int height = renderer.getFontLineSpacing();
        int topInset = renderer.mFontLineSpacingAndAscent;
        Bitmap bitmap = Bitmap.createBitmap((int) Math.ceil(width * emulator.mColumns),
            topInset + height * emulator.mRows, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(Color.BLACK);
            renderer.render(emulator, canvas, topRow, -1, -1, -1, -1);
            assertEquals(color, bitmap.getPixel((int) ((column + 0.5f) * width), topInset + row * height + height / 2));
        } finally {
            bitmap.recycle();
        }
    }

    private static void append(TerminalEmulator emulator, String input) {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        emulator.append(bytes, bytes.length);
    }
}
