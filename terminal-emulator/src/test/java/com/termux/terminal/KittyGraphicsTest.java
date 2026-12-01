package com.termux.terminal;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.Deflater;
import static org.junit.Assert.*;

public class KittyGraphicsTest {
    private static final String PLACEHOLDER = new String(Character.toChars(KittyGraphics.PLACEHOLDER));
    private static final String FIRST = "\u0305", SECOND = "\u030d", THIRD = "\u030e";
    private final StringBuilder output = new StringBuilder();
    private final TerminalEmulator terminal = new TerminalEmulator(new TerminalOutput() {
        @Override public void write(byte[] data, int offset, int count) {
            output.append(new String(data, offset, count, StandardCharsets.UTF_8));
        }
        @Override public void titleChanged(String oldTitle, String newTitle) {}
        @Override public void onCopyTextToClipboard(String text) {}
        @Override public void onPasteTextFromClipboard() {}
        @Override public void onBell() {}
        @Override public void onColorsChanged() {}
    }, 8, 5, 100, null);

    @Test
    public void queriesAreOrderedAndDoNotCreatePlacements() {
        for (byte b : wire("a=q,i=42,f=24,s=1,v=1;AAAA").getBytes(StandardCharsets.UTF_8)) {
            terminal.append(new byte[]{b}, 1);
        }
        input(wire("a=q,i=43,e=T,U=1,C=1") + "\033[c");
        assertTrue(output.toString().startsWith(wire("i=42;OK") + wire("i=43,e=T,U=1,C=1;OK") + "\033[?"));
        assertTrue(tiles(0).isEmpty());
        output.setLength(0);
        input(wire("a=p,i=42"));
        assertTrue(output.toString().contains("ENOENT"));
    }

    @Test
    public void chunkedCompressedRgbaAndQuietReplies() {
        byte[] raw = {(byte) 255, 0, 0, (byte) 255, 0, (byte) 255, 0, (byte) 128};
        Deflater zlib = new Deflater();
        zlib.setInput(raw);
        zlib.finish();
        byte[] bytes = new byte[64];
        int length = zlib.deflate(bytes);
        zlib.end();
        input(wire("a=T,i=31,f=32,o=z,C=1,s=2,v=1,m=1,q=1;" + b64(bytes, 0, 3)));
        assertTrue(tiles(0).isEmpty());
        input(wire("m=0;" + b64(bytes, 3, length - 3)));
        assertEquals("", output.toString());
        assertEquals(0, terminal.getCursorCol());
        assertArrayEquals(new int[]{0xffff0000, 0x8000ff00}, tiles(0).get(0).image().argb());
    }

    @Test
    public void placeholderColorsMarksAndCropFollowTextAcrossInsertAndScroll() {
        long id = 42 + (2L << 24);
        input(wire("a=T,U=1,c=3,r=1,i=" + id + ",p=7,f=24,s=3,v=1;AAAA////AAAA"));
        assertTrue(tiles(0).isEmpty());
        terminal.setCellSize(12, 12);
        input("\033[38:2:0:0:42;58:2::0:0:7m" + PLACEHOLDER + FIRST + FIRST + THIRD + PLACEHOLDER + PLACEHOLDER
            + "\033[39;59m");
        assertEquals(3, terminal.getCursorCol());
        KittyGraphics.Tile first = tiles(0).get(0);
        assertEquals(id, first.imageId());
        assertEquals(3f, first.width(), 0.001f);
        assertEquals(3f, first.sw(), 0.001f);
        input("\r\033[@");
        assertEquals(1f, tiles(0).get(0).x(), 0.001f);
        input("\033[5;1H\n");
        assertEquals(1f, tiles(-1).get(0).x(), 0.001f);
        input("\033[?1049h");
        assertTrue(tiles(0).isEmpty());
        input("\033[?1049l");
        assertEquals(1f, tiles(-1).get(0).x(), 0.001f);
        input(wire("a=d,d=a"));
        assertFalse(tiles(-1).isEmpty());
        input(wire("a=d,d=i,i=" + id + ",p=7"));
        assertTrue(tiles(-1).isEmpty());
    }

    @Test
    public void reflowPreservesPlaceholderAfterCursorAndExplicitSourceColumn() {
        input(wire("a=T,U=1,c=2,r=1,i=42,p=7,f=24,s=2,v=1;////////"));
        input("\033[38;5;42;58;5;7m" + PLACEHOLDER + FIRST + FIRST + PLACEHOLDER + FIRST + SECOND + "\r");
        terminal.resize(4, 5);
        assertEquals(2f, tiles(0).get(0).width(), 0.001f);
        input("\033[1;1H ");
        KittyGraphics.Tile tile = tiles(0).get(0);
        assertEquals(1f, tile.x(), 0.001f);
        assertEquals(1f, tile.sx(), 0.001f);
    }

    @Test
    public void relativeChildFollowsVirtualParentAndDiesWithIt() {
        input(wire("a=T,U=1,c=1,r=1,i=42,p=7,f=24,s=1,v=1;AAAA"));
        input(wire("a=t,i=43,f=24,s=1,v=1;////"));
        input(wire("a=p,i=43,p=8,P=42,Q=7,H=2,c=1,r=1"));
        assertEquals(0, terminal.getCursorCol());
        assertTrue(tiles(0).isEmpty());
        input("\033[38;5;42;58;5;7m" + PLACEHOLDER + "\033[0m");
        terminal.graphics().prepareViewport(terminal.getScreen(), 0, 5, 8, 12, 12);
        assertEquals(2f, tiles(0).get(1).x(), 0.001f);
        input(wire("a=d,d=i,i=42,p=7"));
        assertTrue(tiles(0).isEmpty());
        input(wire("a=p,i=43"));
        assertTrue(output.toString().contains("ENOENT"));
    }

    @Test
    public void animationLoadsPlaysComposesAndStops() {
        input(wire("a=T,i=1,f=24,s=1,v=1,c=1,r=1,C=1;/wAA"));
        input(wire("a=f,i=1,f=24,s=1,v=1,z=50;AP8A"));
        assertTrue(output.toString().contains("i=1,r=2;OK"));
        input(wire("a=a,i=1,r=1,z=50,s=3"));
        assertEquals(50, terminal.graphics().updateAnimations(1000));
        assertEquals(0xffff0000, tiles(0).get(0).image().argb()[0]);
        terminal.graphics().updateAnimations(1050);
        assertEquals(0xff00ff00, tiles(0).get(0).image().argb()[0]);
        input(wire("a=c,i=1,r=2,c=1") + wire("a=a,i=1,c=1,s=1"));
        assertEquals(Long.MAX_VALUE, terminal.graphics().updateAnimations(1100));
        assertEquals(0xff00ff00, tiles(0).get(0).image().argb()[0]);
    }

    @Test
    public void deletesAndScreenClearingDoNotLeaveOrdinaryPlacements() {
        input(wire("a=T,i=77,f=24,s=1,v=1,c=1,r=1,C=1;////"));
        assertEquals(1, tiles(0).size());
        input("\033[2J");
        assertTrue(tiles(0).isEmpty());
        input(wire("a=p,i=77,C=1"));
        assertTrue(output.toString().contains("ENOENT"));
        input(wire("a=T,i=77,f=24,s=1,v=1,c=1,r=1,C=1;////"));
        assertEquals(1, tiles(0).size());
        input(wire("a=d,d=I,i=77"));
        assertTrue(tiles(0).isEmpty());
    }

    @Test
    public void invalidChunkCannotLeakIntoTextOrCompleteLater() {
        input(wire("a=T,i=31,f=24,s=2,v=1,m=1;AAAA") + wire("m=1;bad/escape!"));
        assertTrue(output.toString().contains("EINVAL"));
        input(wire("m=0;AAAA") + "hello");
        assertTrue(tiles(0).isEmpty());
        assertEquals("hello", terminal.getScreen().getTranscriptText().trim());
    }

    private static String wire(String command) { return "\033_G" + command + "\033\\"; }

    private static String b64(byte[] bytes, int offset, int length) {
        return Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(bytes, offset, offset + length));
    }

    private void input(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        terminal.append(bytes, bytes.length);
    }

    private List<KittyGraphics.Tile> tiles(int row) {
        TerminalBuffer screen = terminal.getScreen();
        return terminal.graphics().tilesForRow(screen.allocateFullLineIfNecessary(screen.externalToInternalRow(row)),
            row, terminal.mColumns, terminal.getCellWidth(), terminal.getCellHeight());
    }
}
