package com.termux.terminal;

import android.view.KeyEvent;
import org.junit.Test;

import static com.termux.terminal.KeyHandler.KEYMOD_ALT;
import static com.termux.terminal.KeyHandler.KEYMOD_CTRL;
import static com.termux.terminal.KeyHandler.KEYMOD_SHIFT;
import static org.junit.Assert.assertEquals;

public class KeyHandlerTest {
    @Test
    public void controlNavigationKeepsTheModifierInBothCursorModes() {
        assertEquals("\033[D", code(KeyEvent.KEYCODE_DPAD_LEFT, 0));
        assertEquals("\033OD", KeyHandler.getCode(KeyEvent.KEYCODE_DPAD_LEFT, 0, true, false));
        assertEquals("\033[1;5D", code(KeyEvent.KEYCODE_DPAD_LEFT, KEYMOD_CTRL));
        assertEquals("\033[1;5C", KeyHandler.getCode(KeyEvent.KEYCODE_DPAD_RIGHT, KEYMOD_CTRL, true, false));
        assertEquals("\033[1;5A", code(KeyEvent.KEYCODE_DPAD_UP, KEYMOD_CTRL));
        assertEquals("\033[1;5B", code(KeyEvent.KEYCODE_DPAD_DOWN, KEYMOD_CTRL));
        assertEquals("\033[1;5H", code(KeyEvent.KEYCODE_MOVE_HOME, KEYMOD_CTRL));
        assertEquals("\033[1;5F", code(KeyEvent.KEYCODE_MOVE_END, KEYMOD_CTRL));
        assertEquals("\033[5;5~", code(KeyEvent.KEYCODE_PAGE_UP, KEYMOD_CTRL));
        assertEquals("\033[6;5~", code(KeyEvent.KEYCODE_NUMPAD_3, KEYMOD_CTRL));
        assertEquals("\033[2;5~", code(KeyEvent.KEYCODE_INSERT, KEYMOD_CTRL));
    }

    @Test
    public void editingKeysPreservePlainAndModifiedForms() {
        assertEquals("\033", code(KeyEvent.KEYCODE_ESCAPE, 0));
        assertEquals("\033\033", code(KeyEvent.KEYCODE_ESCAPE, KEYMOD_ALT));
        assertEquals("\033[3~", code(KeyEvent.KEYCODE_FORWARD_DEL, 0));
        assertEquals("\033[3;5~", code(KeyEvent.KEYCODE_FORWARD_DEL, KEYMOD_CTRL));
        assertEquals("\177", code(KeyEvent.KEYCODE_DEL, 0));
        assertEquals("\033\177", code(KeyEvent.KEYCODE_DEL, KEYMOD_ALT));
        assertEquals("\033[127;5u", code(KeyEvent.KEYCODE_DEL, KEYMOD_CTRL));
        assertEquals("\t", code(KeyEvent.KEYCODE_TAB, 0));
        assertEquals("\033[Z", code(KeyEvent.KEYCODE_TAB, KEYMOD_SHIFT));
        assertEquals("\033[9;5u", code(KeyEvent.KEYCODE_TAB, KEYMOD_CTRL));
        assertEquals("\033[9;6u", code(KeyEvent.KEYCODE_TAB, KEYMOD_CTRL | KEYMOD_SHIFT));
        assertEquals("\r", code(KeyEvent.KEYCODE_ENTER, 0));
        assertEquals("\033\r", code(KeyEvent.KEYCODE_ENTER, KEYMOD_ALT));
        assertEquals("\033[13;2u", code(KeyEvent.KEYCODE_ENTER, KEYMOD_SHIFT));
        assertEquals("\033[13;5u", code(KeyEvent.KEYCODE_ENTER, KEYMOD_CTRL));
        assertEquals("\033[13;2u", KeyHandler.getCode(KeyEvent.KEYCODE_NUMPAD_ENTER, KEYMOD_SHIFT, false, true));
    }

    @Test
    public void controlTextUsesTerminalAliasesWithoutMaskingOtherCharacters() {
        for (int letter = 'a'; letter <= 'z'; letter++) {
            assertEquals(letter - 'a' + 1, KeyHandler.getControlCodePoint(letter));
            assertEquals(letter - 'a' + 1, KeyHandler.getControlCodePoint(Character.toUpperCase(letter)));
        }
        assertEquals(0, KeyHandler.getControlCodePoint('2'));
        assertEquals(0, KeyHandler.getControlCodePoint('@'));
        assertEquals(27, KeyHandler.getControlCodePoint('3'));
        assertEquals(31, KeyHandler.getControlCodePoint('/'));
        assertEquals(127, KeyHandler.getControlCodePoint('8'));
        assertEquals('0', KeyHandler.getControlCodePoint('0'));
        assertEquals('1', KeyHandler.getControlCodePoint('1'));
        assertEquals('.', KeyHandler.getControlCodePoint('.'));
        assertEquals('ñ', KeyHandler.getControlCodePoint('ñ'));
        assertEquals(3, KeyHandler.getControlCodePoint(3));
    }

    private static String code(int key, int modifiers) {
        return KeyHandler.getCode(key, modifiers, false, false);
    }
}
