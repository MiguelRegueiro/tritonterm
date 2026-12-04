package com.termux.terminal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Targets for OSC 8 cells and recognition of printed web addresses. */
final class TerminalLinks {
    private static final int MAX_TARGETS = 2048;
    private static final Pattern WEB_ADDRESS = Pattern.compile("(?i)\\bhttps?://[^\\s<>\\\"'\\p{Cntrl}\\u2500-\\u259f]+");
    private static final int LINK_STYLE = TextStyle.CHARACTER_ATTRIBUTE_UNDERLINE;
    private static final int LABEL_STYLE = LINK_STYLE | TextStyle.CHARACTER_ATTRIBUTE_BOLD;
    private final Map<Integer, String> targets = new LinkedHashMap<>();
    private final Map<String, Integer> ids = new HashMap<>();
    private int nextId = 1;

    int register(String target) {
        if (!isWebAddress(target)) return 0;
        Integer existing = ids.get(target);
        if (existing != null) return existing;
        if (targets.size() == MAX_TARGETS) {
            Integer oldest = targets.keySet().iterator().next();
            ids.remove(targets.remove(oldest));
        }
        int id = nextId++;
        targets.put(id, target);
        ids.put(target, id);
        return id;
    }

    String get(int id) {
        return targets.get(id);
    }

    static String printedAddressAt(String text, int offset) {
        Matcher addresses = WEB_ADDRESS.matcher(text);
        while (addresses.find() && addresses.start() <= offset) {
            if (offset >= addresses.end()) continue;
            String address = trimTrailingPunctuation(addresses.group());
            if (offset < addresses.start() + address.length() && isWebAddress(address)) return address;
        }
        return null;
    }

    /** Stock elio draws a bold, underlined label followed by an underlined "(address)". */
    static String elioPreviewAddressAt(TerminalRow row, int column, int columns) {
        if (column > 0 && row.findStartOfColumn(column - 1) == row.findStartOfColumn(column)) column--;
        long style = row.getStyle(column);
        int color = TextStyle.decodeForeColor(style);
        int effect = TextStyle.decodeEffect(style) & LABEL_STYLE;
        int addressStart = column;
        if (effect == LABEL_STYLE) {
            while (addressStart < columns && hasPreviewStyle(row, addressStart, color, LABEL_STYLE)) {
                addressStart++;
            }
            if (addressStart == columns || row.mText[row.findStartOfColumn(addressStart)] != ' ') return null;
            addressStart++;
        } else if (effect == LINK_STYLE) {
            while (addressStart > 0 && hasPreviewStyle(row, addressStart - 1, color, LINK_STYLE)) {
                addressStart--;
            }
        } else {
            return null;
        }
        if (addressStart == columns || !hasPreviewStyle(row, addressStart, color, LINK_STYLE)) return null;
        int start = row.findStartOfColumn(addressStart);
        if (row.mText[start] != '(') return null;
        int addressEnd = addressStart + 1;
        while (addressEnd < columns && hasPreviewStyle(row, addressEnd, color, LINK_STYLE)) {
            addressEnd++;
        }
        int end = row.findStartOfColumn(addressEnd);
        int depth = 1;
        for (int i = start + 1; i < end; i++) {
            if (row.mText[i] == '(') depth++;
            if (row.mText[i] == ')' && --depth == 0) {
                if (effect == LINK_STYLE && row.findStartOfColumn(column) > i) return null;
                String address = new String(row.mText, start + 1, i - start - 1);
                return isWebAddress(address) ? address : "";
            }
        }
        // The pane can clip a URL mid-path. Block ordinary URL detection for that fragment.
        return "";
    }

    private static boolean hasPreviewStyle(TerminalRow row, int column, int color, int effect) {
        long style = row.getStyle(column);
        return TextStyle.decodeForeColor(style) == color && (TextStyle.decodeEffect(style) & LABEL_STYLE) == effect;
    }

    private static boolean isWebAddress(String target) {
        try {
            URI uri = new URI(target);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                && uri.getRawAuthority() != null && !uri.getRawAuthority().isEmpty()
                && uri.getRawAuthority().indexOf('@') < 0;
        } catch (URISyntaxException ignored) {
            return false;
        }
    }

    private static String trimTrailingPunctuation(String address) {
        int end = address.length();
        int parentheses = 0, brackets = 0, braces = 0;
        for (int i = 0; i < end; i++) {
            switch (address.charAt(i)) {
                case '(': parentheses++; break;
                case ')': parentheses--; break;
                case '[': brackets++; break;
                case ']': brackets--; break;
                case '{': braces++; break;
                case '}': braces--; break;
            }
        }
        while (end > 0) {
            char last = address.charAt(end - 1);
            if (last == ')' && parentheses < 0) parentheses++;
            else if (last == ']' && brackets < 0) brackets++;
            else if (last == '}' && braces < 0) braces++;
            else if (".,;!?".indexOf(last) < 0) break;
            end--;
        }
        return address.substring(0, end);
    }
}
