package com.termux.terminal;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Kitty graphics state for one terminal screen buffer. Owned by the terminal session thread. */
public final class KittyGraphics {
    private static final long IMAGE_BUDGET = 64L * 1024 * 1024;
    private static final int PLACEMENT_LIMIT = 2048;
    private static final int IMAGE_LIMIT = 1024;
    public static final int PLACEHOLDER = KittyPlaceholders.CODE_POINT;

    private final Map<Long, Image> images = new LinkedHashMap<>();
    private final List<Placement> placements = new ArrayList<>();
    private final Map<Placement, Origin> virtualOrigins = new HashMap<>();
    private Upload upload;
    private long nextId = 1, nextAnonymousId = -1;
    private long retainedBytes;

    private record Command(Map<Character, String> keys, String payload) {
        static Command parse(String source) {
            int delimiter = source.indexOf(';');
            String controls = source.substring(1, delimiter < 0 ? source.length() : delimiter);
            Map<Character, String> keys = new LinkedHashMap<>();
            if (!controls.isEmpty()) {
                for (String field : controls.split(",", -1)) {
                    if (field.length() < 3 || field.charAt(1) != '=') throw new IllegalArgumentException("Invalid control field");
                    keys.put(field.charAt(0), field.substring(2));
                }
            }
            return new Command(keys, delimiter < 0 ? "" : source.substring(delimiter + 1));
        }

        char character(char key, char fallback) {
            String value = keys.get(key);
            if (value == null) return fallback;
            if (value.length() != 1) throw new IllegalArgumentException("Expected a single character");
            return value.charAt(0);
        }

        long unsigned(char key) {
            String value = keys.get(key);
            if (value == null) return 0;
            long number = Long.parseLong(value);
            if (number < 0 || number > 0xffffffffL) throw new IllegalArgumentException("Invalid unsigned value");
            return number;
        }

        int dimension(char key) {
            long value = unsigned(key);
            if (value > 10_000) throw new IllegalArgumentException("Image geometry exceeds limit");
            return (int) value;
        }

        int signed(char key) {
            return Integer.parseInt(keys.getOrDefault(key, "0"));
        }
    }

    private record Upload(Command first, ByteArrayOutputStream bytes) {}

    private static final class Image {
        final long id, number;
        private KittyImage pixels;
        KittyAnimation animation;

        Image(long id, long number, KittyImage pixels) {
            this.id = id;
            this.number = number;
            this.pixels = pixels;
        }

        KittyAnimation animation() {
            if (animation == null) {
                animation = new KittyAnimation(pixels);
                pixels = null;
            }
            return animation;
        }

        KittyImage current() { return animation == null ? pixels : animation.current(); }
        long bytes() { return animation == null ? pixels.retainedBytes() : animation.retainedBytes(); }
    }

    private static final class Placement {
        final long image, id;
        final boolean virtual;
        final int sourceX, sourceY, sourceWidth, sourceHeight;
        final int cols, rows, offsetX, offsetY, z;
        final int parentX, parentY;
        Placement parent;
        int column, row;
        int topClip = Integer.MIN_VALUE, bottomClip = Integer.MAX_VALUE;

        Placement(Image image, Command command, TerminalEmulator terminal) {
            this.image = image.id;
            id = command.unsigned('p');
            virtual = command.unsigned('U') == 1;
            sourceX = command.dimension('x');
            sourceY = command.dimension('y');
            int w = command.dimension('w'), h = command.dimension('h');
            KittyImage pixels = image.current();
            sourceWidth = Math.min(w == 0 ? pixels.width : w, pixels.width - sourceX);
            sourceHeight = Math.min(h == 0 ? pixels.height : h, pixels.height - sourceY);
            if (sourceWidth <= 0 || sourceHeight <= 0) throw new IllegalArgumentException("Source rectangle outside image");
            cols = command.dimension('c');
            rows = command.dimension('r');
            offsetX = Math.min(command.dimension('X'), Math.max(0, (int) terminal.getCellWidth() - 1));
            offsetY = Math.min(command.dimension('Y'), terminal.getCellHeight() - 1);
            z = command.signed('z');
            parentX = command.signed('H');
            parentY = command.signed('V');
            column = terminal.getCursorCol();
            row = terminal.getCursorRow();
        }

        Geometry geometry(float cellWidth, float cellHeight) {
            float w = sourceWidth / cellWidth, h = sourceHeight / cellHeight;
            float dx = virtual ? 0 : Math.min(offsetX, Math.max(0, cellWidth - 1)) / cellWidth;
            float dy = virtual ? 0 : Math.min(offsetY, Math.max(0, cellHeight - 1)) / cellHeight;
            float availableWidth = cols == 0 ? (virtual ? (float) Math.ceil(w) : Float.POSITIVE_INFINITY) : cols - dx;
            float availableHeight = rows == 0 ? (virtual ? (float) Math.ceil(h) : Float.POSITIVE_INFINITY) : rows - dy;
            if (!virtual && cols != 0 && rows != 0) return new Geometry(dx, dy, availableWidth, availableHeight);
            if (virtual || cols != 0 || rows != 0) {
                float scale = Math.min(availableWidth / w, availableHeight / h);
                w *= scale;
                h *= scale;
            }
            if (virtual) {
                dx += (availableWidth - w) / 2;
                dy += (availableHeight - h) / 2;
            }
            return new Geometry(dx, dy, w, h);
        }
    }

    private record Origin(float column, float row) {}

    private static final class PlacementException extends IllegalArgumentException {
        final String code;

        PlacementException(String code) {
            this.code = code;
        }
    }

    private record Geometry(float x, float y, float width, float height) {}

    /** Source coordinates are pixels and destination coordinates are terminal cells. */
    public record Tile(KittyImage image, long imageId, int z, float sx, float sy, float sw, float sh,
                       float x, float y, float width, float height) {}

    private static final Comparator<Tile> Z_ORDER = Comparator.comparingInt(Tile::z).thenComparingLong(Tile::imageId);

    void clear() {
        images.clear();
        placements.clear();
        virtualOrigins.clear();
        retainedBytes = 0;
        cancelUpload();
    }

    void cancelUpload() { upload = null; }

    void handle(String source, TerminalEmulator terminal, TerminalOutput output) {
        Command command;
        try {
            command = Command.parse(source);
        } catch (IllegalArgumentException ex) {
            cancelUpload();
            return;
        }
        if (upload != null && !command.keys.containsKey('a') && !command.keys.containsKey('i')
            && !command.keys.containsKey('I')) {
            Command first = upload.first;
            try {
                transmit(first, command, terminal, output);
            } catch (IllegalArgumentException | IOException ex) {
                cancelUpload();
                reply(output, first, 0, "EINVAL:" + ex.getMessage());
            } catch (IndexOutOfBoundsException ex) {
                cancelUpload();
                reply(output, first, 0, "ENOENT:Frame not found");
            } catch (IllegalStateException ex) {
                cancelUpload();
                reply(output, first, 0, "ENOSPC:Frame limit reached");
            }
            return;
        }
        try {
            char action = command.character('a', 't');
            switch (action) {
                case 'q' -> {
                    if (command.keys.containsKey('e')) featureQuery(command, output);
                    else transmit(command, command, terminal, output);
                }
                case 't', 'T', 'f' -> {
                    if (action == 'f' && upload != null && !command.keys.containsKey('i') && !command.keys.containsKey('I')) {
                        transmit(upload.first, command, terminal, output);
                    } else {
                        transmit(command, command, terminal, output);
                    }
                }
                case 'a', 'c' -> animate(command, output, action);
                case 'p' -> {
                    Image image = find(command);
                    if (image == null) reply(output, command, 0, "ENOENT:Image not found");
                    else if (place(image, command, terminal)) reply(output, command, image.id, "OK");
                    else reply(output, command, image.id, "ENOSPC:Placement limit reached");
                }
                case 'd' -> {
                    cancelUpload();
                    delete(command, terminal);
                }
                default -> reply(output, command, 0, "ENOTSUP:Unsupported graphics action");
            }
        } catch (PlacementException ex) {
            reply(output, command, 0, ex.code + ":Invalid placement");
        } catch (IllegalArgumentException | IOException ex) {
            if (!command.keys.containsKey('e')) cancelUpload();
            reply(output, command, 0, "EINVAL:" + ex.getMessage());
        } catch (IndexOutOfBoundsException ex) {
            cancelUpload();
            reply(output, command, 0, "ENOENT:Frame not found");
        } catch (IllegalStateException ex) {
            cancelUpload();
            reply(output, command, 0, "ENOSPC:Frame limit reached");
        }
    }

    private void transmit(Command first, Command chunk, TerminalEmulator terminal, TerminalOutput output) throws IOException {
        boolean continuing = first != chunk;
        if (!continuing) cancelUpload();
        long more = chunk.unsigned('m');
        if (more > 1) throw new IllegalArgumentException("Invalid continuation flag");
        char action = first.character('a', 't');
        char medium = first.character('t', 'd');
        byte[] bytes = Base64.getDecoder().decode(chunk.payload);
        if (medium != 'd') {
            TerminalOutput.GraphicsTransfer transfer = output.graphicsTransfer();
            if (transfer == null || "fts".indexOf(medium) < 0) {
                reply(output, first, 0, "ENOTSUP:Unsupported transfer medium");
                return;
            }
            if (more != 0 || continuing) throw new IOException("Only direct transfers can be chunked");
            String path = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            bytes = transfer.read(medium, path, first.unsigned('O'), first.unsigned('S'), KittyImage.MAX_BYTES);
        }
        if (continuing || more == 1) {
            if (upload == null) upload = new Upload(first, new ByteArrayOutputStream());
            if (bytes.length > KittyImage.MAX_BYTES - upload.bytes.size()) throw new IOException("Upload exceeds graphics quota");
            upload.bytes.write(bytes);
            if (more == 1) return;
            bytes = upload.bytes.toByteArray();
            cancelUpload();
        }

        char compression = first.character('o', '\0');
        if (compression != 0 && compression != 'z') throw new IOException("Unknown compression method");
        int format = first.keys.containsKey('f') ? first.dimension('f') : 32;
        KittyImage pixels = KittyImage.decode(bytes, format, first.dimension('s'), first.dimension('v'),
            compression == 'z', first.unsigned('S'));
        if (action == 'q') {
            if (first.unsigned('i') == 0) throw new IllegalArgumentException("Expected image id for query");
            reply(output, first, 0, "OK");
            return;
        }
        if (action == 'f') {
            uploadFrame(first, chunk, pixels, output);
            return;
        }
        long id = first.unsigned('i'), number = first.unsigned('I');
        if (id != 0 && number != 0) throw new IllegalArgumentException("Specify either i or I");
        if (id == 0) id = number == 0 ? nextAnonymousId-- : reserveId();
        if (id < 0 && action == 't') return;
        Image image = new Image(id, number, pixels);
        // Validate placement geometry before replacing an older image with the same id.
        Placement placement = action == 'T' ? new Placement(image, first, terminal) : null;
        long cursorPolicy = placement == null ? 0 : first.unsigned('C');
        if (placement != null) {
            resolveParent(placement, first);
            for (Placement parent = placement.parent; parent != null; parent = parent.parent) {
                if (parent.image == id) throw new PlacementException("ECYCLE");
            }
        }
        if (pixels.retainedBytes() > IMAGE_BUDGET) {
            reply(output, first, id, "ENOSPC:Image quota reached");
            return;
        }
        removeImage(id);
        makeRoom(pixels.retainedBytes());
        images.put(id, image);
        retainedBytes += pixels.retainedBytes();
        if (placement != null && placement.parent != null && !placements.contains(placement.parent)) {
            reply(output, first, id, "ENOSPC:Parent exceeded graphics quota");
        } else if (placement != null && !addPlacement(placement, terminal, cursorPolicy)) {
            reply(output, first, id, "ENOSPC:Placement limit reached");
        } else {
            reply(output, first, id, "OK");
        }
    }

    private long reserveId() {
        while (images.containsKey(nextId)) nextId = (nextId & 0x7fffffffL) + 1;
        long id = nextId;
        nextId = (nextId & 0x7fffffffL) + 1;
        return id;
    }

    private void makeRoom(long cost) {
        while (!images.isEmpty() && (retainedBytes + cost > IMAGE_BUDGET || images.size() >= IMAGE_LIMIT)) {
            long victim = images.keySet().iterator().next();
            for (long id : images.keySet()) {
                if (placements.stream().noneMatch(p -> p.image == id)) {
                    victim = id;
                    break;
                }
            }
            removeImage(victim);
        }
    }

    private void removeImage(long id) {
        Image removed = images.remove(id);
        if (removed != null) retainedBytes -= removed.bytes();
        removePlacements(p -> p.image == id);
    }

    private void removePlacements(Predicate<Placement> matches) {
        if (placements.isEmpty()) return;
        Set<Placement> removed = new HashSet<>();
        for (Placement p : placements) if (matches.test(p)) removed.add(p);
        if (removed.isEmpty()) return;
        Set<Long> descendants = new HashSet<>();
        for (Placement p : placements) {
            for (Placement parent = p.parent; parent != null; parent = parent.parent) {
                if (removed.contains(parent)) {
                    descendants.add(p.image);
                    removed.add(p);
                    break;
                }
            }
        }
        placements.removeAll(removed);
        virtualOrigins.keySet().removeAll(removed);
        for (Placement p : removed) if (p.image < 0) descendants.add(p.image);
        for (long id : descendants) {
            if (placements.stream().noneMatch(p -> p.image == id)) {
                Image child = images.remove(id);
                if (child != null) retainedBytes -= child.bytes();
            }
        }
    }

    private Image find(Command command) {
        long id = command.unsigned('i'), number = command.unsigned('I');
        if (id != 0 && number != 0) throw new IllegalArgumentException("Specify either i or I");
        if (id != 0) return images.get(id);
        Image newest = null;
        if (number != 0) for (Image image : images.values()) if (image.number == number) newest = image;
        return newest;
    }

    private boolean place(Image image, Command command, TerminalEmulator terminal) {
        // Parse policy before inserting the placement.
        long cursor = command.unsigned('C');
        Placement placement = new Placement(image, command, terminal);
        resolveParent(placement, command);
        return addPlacement(placement, terminal, cursor);
    }

    private void resolveParent(Placement placement, Command command) {
        long image = command.unsigned('P'), id = command.unsigned('Q');
        if (image == 0) return;
        if (placement.virtual) throw new PlacementException("EINVAL");
        for (Placement candidate : placements) {
            if (candidate.image == image && candidate.id == id) {
                placement.parent = candidate;
                break;
            }
        }
        if (placement.parent == null) throw new PlacementException("ENOPARENT");
        int depth = 1;
        for (Placement p = placement.parent; p != null; p = p.parent, depth++) {
            if (placement.id != 0 && p.image == placement.image && p.id == placement.id) {
                throw new PlacementException("ECYCLE");
            }
            if (depth > 8) throw new PlacementException("ETOODEEP");
        }
    }

    private boolean addPlacement(Placement placement, TerminalEmulator terminal, long cursorPolicy) {
        int existing = -1;
        if (placement.id != 0) {
            for (int i = 0; i < placements.size(); i++) {
                Placement p = placements.get(i);
                if (p.image == placement.image && p.id == placement.id) {
                    existing = i;
                    break;
                }
            }
        }
        if (existing < 0 && placements.size() >= PLACEMENT_LIMIT) return false;
        if (existing >= 0) {
            Placement old = placements.set(existing, placement);
            virtualOrigins.remove(old);
            for (Placement p : placements) if (p.parent == old) p.parent = placement;
        } else placements.add(placement);
        if (!placement.virtual && placement.parent == null && cursorPolicy != 1) {
            Geometry g = placement.geometry(terminal.getCellWidth(), terminal.getCellHeight());
            terminal.advanceAfterGraphic(placement.cols != 0 ? placement.cols : (int) Math.ceil(g.x + g.width),
                placement.rows != 0 ? placement.rows : (int) Math.ceil(g.y + g.height));
        }
        return true;
    }

    private static void reply(TerminalOutput output, Command command, long resolvedId, String message) {
        try {
            long quiet = command.unsigned('q'), requested = command.unsigned('i'), number = command.unsigned('I');
            if (quiet == 2 || (quiet == 1 && message.equals("OK")) || (requested == 0 && number == 0)) return;
            long id = requested != 0 ? requested : resolvedId;
            long placement = command.unsigned('p');
            String fields = id == 0 ? "" : "i=" + id;
            if (number != 0) fields += (fields.isEmpty() ? "" : ",") + "I=" + number;
            if (placement != 0) fields += ",p=" + placement;
            // Do not put untrusted exception details into the PTY response.
            int separator = message.indexOf(':');
            if (separator >= 0) message = message.substring(0, separator) + ":Graphics request failed";
            output.write("\033_G" + fields + ";" + message + "\033\\");
        } catch (IllegalArgumentException ignored) {
            // An unparseable id cannot be used to address a reply.
        }
    }

    private static void featureQuery(Command command, TerminalOutput output) {
        long id = command.unsigned('i');
        if (id == 0 || command.unsigned('q') != 0) return;
        char action = command.character('e', '\0');
        boolean supported = "tTpdqfac".indexOf(action) >= 0;
        StringBuilder fields = new StringBuilder("i=").append(id);
        if (supported) {
            fields.append(",e=").append(action);
            if ((action == 'p' || action == 'T') && command.unsigned('U') == 1) fields.append(",U=1");
            if (action == 'p' || action == 'T') {
                if (command.unsigned('C') == 1) fields.append(",C=1");
                for (char key : new char[]{'p', 'P', 'Q', 'x', 'y', 'w', 'h', 'X', 'Y', 'c', 'r'}) {
                    appendUnsignedFeature(fields, command, key);
                }
                for (char key : new char[]{'H', 'V', 'z'}) {
                    int value = command.signed(key);
                    if (value != 0) fields.append(',').append(key).append('=').append(value);
                }
            }
            if (action == 'f') {
                for (char key : new char[]{'r', 'c', 'X', 'Y'}) appendUnsignedFeature(fields, command, key);
            }
            if (action == 'a') {
                for (char key : new char[]{'r', 'c', 's', 'v'}) appendUnsignedFeature(fields, command, key);
            }
            if (action == 'c') {
                for (char key : new char[]{'r', 'c', 'X', 'Y', 'x', 'y', 'w', 'h', 'C'}) appendUnsignedFeature(fields, command, key);
            }
            if ("tTqf".indexOf(action) >= 0) {
                for (char key : new char[]{'s', 'v', 'S', 'O'}) appendUnsignedFeature(fields, command, key);
                if (command.unsigned('N') == 1) fields.append(",N=1");
                long f = command.unsigned('f');
                if (f == 8 || f == 16 || f == 24 || f == 100) fields.append(",f=").append(f);
                if (command.character('o', '\0') == 'z') fields.append(",o=z");
                char medium = command.character('t', 'd');
                if (output.graphicsTransfer() != null && "fts".indexOf(medium) >= 0) fields.append(",t=").append(medium);
            }
        }
        output.write("\033_G" + fields + ";OK\033\\");
    }

    private static void appendUnsignedFeature(StringBuilder fields, Command command, char key) {
        long value = command.unsigned(key);
        if (value != 0) fields.append(',').append(key).append('=').append(value);
    }

    private void uploadFrame(Command command, Command last, KittyImage pixels, TerminalOutput output) {
        Image image = find(command);
        if (image == null) {
            reply(output, command, 0, "ENOENT:Image not found");
            return;
        }
        int target = command.dimension('r'), base = command.dimension('c');
        int x = command.dimension('x'), y = command.dimension('y');
        int background = Integer.rotateRight((int) command.unsigned('Y'), 8);
        boolean overwrite = command.unsigned('X') == 1;
        int gap = command.signed('z');
        KittyAnimation animation = image.animation();
        if (target == 0 && retainedBytes + image.current().retainedBytes() > IMAGE_BUDGET) {
            reply(output, command, image.id, "ENOSPC:Animation quota reached");
            return;
        }
        long previous = image.bytes();
        animation.upload(pixels, target, base, x, y, background, overwrite, gap);
        retainedBytes += image.bytes() - previous;
        long quiet = last.unsigned('q') == 0 ? command.unsigned('q') : last.unsigned('q');
        if (quiet == 0) {
            long number = command.unsigned('I');
            output.write("\033_Gi=" + image.id + (number == 0 ? "" : ",I=" + number)
                + ",r=" + (target == 0 ? animation.size() : target) + ";OK\033\\");
        }
    }

    private void animate(Command command, TerminalOutput output, char action) {
        Image image = find(command);
        if (image == null) {
            reply(output, command, 0, "ENOENT:Image not found");
            return;
        }
        KittyAnimation animation = image.animation();
        if (action == 'a') {
            animation.control(command.dimension('c'), command.dimension('r'), command.signed('z'),
                command.dimension('s'), command.unsigned('v'));
        } else {
            animation.compose(command.dimension('r'), command.dimension('c'), command.dimension('X'),
                command.dimension('Y'), command.dimension('x'), command.dimension('y'), command.dimension('w'),
                command.dimension('h'), command.unsigned('C') == 1);
            reply(output, command, image.id, "OK");
        }
    }

    public long updateAnimations(long now) {
        long next = Long.MAX_VALUE;
        for (Image image : images.values()) {
            if (image.animation != null && placements.stream().anyMatch(p -> p.image == image.id)) {
                next = Math.min(next, image.animation.update(now));
            }
        }
        return next;
    }

    private void delete(Command command, TerminalEmulator terminal) {
        char selector = command.character('d', 'a');
        char kind = Character.toLowerCase(selector);
        boolean free = Character.isUpperCase(selector);
        long target = command.unsigned('i'), placement = command.unsigned('p');
        long x = command.unsigned('x'), y = command.unsigned('y');
        int z = command.signed('z');
        if (kind == 'f') {
            Image image = find(command);
            int frame = Math.max(1, command.dimension('r'));
            if (image == null) return;
            if (image.animation == null || image.animation.size() == 1) {
                if (free) removeImage(image.id);
            } else {
                long before = image.bytes();
                image.animation.delete(Math.min(frame, image.animation.size()));
                retainedBytes += image.bytes() - before;
            }
            return;
        }
        if ("acpqxyz".indexOf(kind) >= 0) {
            prepareViewport(terminal.getScreen(), 0, terminal.mRows, terminal.mColumns,
                terminal.getCellWidth(), terminal.getCellHeight());
        }
        Set<Long> removed = new HashSet<>();
        Image newest = kind == 'n' ? find(command) : null;
        removePlacements(p -> {
            Image image = images.get(p.image);
            Geometry g = p.geometry(terminal.getCellWidth(), terminal.getCellHeight());
            Origin origin = origin(p);
            float left = origin == null ? Float.POSITIVE_INFINITY : origin.column + g.x;
            float top = origin == null ? Float.POSITIVE_INFINITY : origin.row + g.y;
            float pTop = Math.max(top, p.topClip), pBottom = Math.min(top + g.height, p.bottomClip);
            boolean atX = x > 0 && left < x && left + g.width > x - 1;
            boolean atY = y > 0 && pTop < y && pBottom > y - 1;
            if (p.virtual && kind != 'i' && kind != 'n' && kind != 'r') return false;
            boolean matches = switch (kind) {
                case 'i' -> p.image == target && (placement == 0 || placement == p.id);
                case 'n' -> image == newest && (placement == 0 || placement == p.id);
                case 'a' -> pBottom > 0 && pTop < terminal.mRows;
                case 'c' -> left < terminal.getCursorCol() + 1 && left + g.width > terminal.getCursorCol()
                    && pTop < terminal.getCursorRow() + 1 && pBottom > terminal.getCursorRow();
                case 'r' -> p.image >= x && p.image <= y;
                case 'p' -> atX && atY;
                case 'q' -> atX && atY && p.z == z;
                case 'x' -> atX;
                case 'y' -> atY;
                case 'z' -> p.z == z;
                default -> false;
            };
            if (matches) removed.add(p.image);
            return matches;
        });
        if (!free) return;
        if (kind == 'i' && placement == 0) removed.add(target);
        if (kind == 'r' || kind == 'n' || kind == 'a') {
            for (Image image : images.values()) {
                if ((kind == 'r' && image.id >= x && image.id <= y)
                    || (kind == 'n' && placement == 0 && image == newest)
                    || kind == 'a') removed.add(image.id);
            }
        }
        for (long id : removed) {
            if (placements.stream().noneMatch(p -> p.image == id)) removeImage(id);
        }
    }

    void eraseScreen(boolean includeHistory, float cw, float ch) {
        removePlacements(p -> {
            if (p.virtual) return false;
            Origin origin = origin(p);
            Geometry g = p.geometry(cw, ch);
            return includeHistory || origin == null || (origin.row + g.y + g.height > 0 && p.bottomClip > 0);
        });
        Set<Long> referenced = new HashSet<>();
        for (Placement p : placements) referenced.add(p.image);
        for (long id : new ArrayList<>(images.keySet())) {
            if (!referenced.contains(id)) removeImage(id);
        }
    }

    void onResize(int verticalShrink, int history, float cw, float ch) {
        if (verticalShrink > 0) {
            for (Placement p : placements) {
                if (p.virtual || p.parent != null) continue;
                p.row -= verticalShrink;
                if (p.topClip != Integer.MIN_VALUE) p.topClip -= verticalShrink;
                if (p.bottomClip != Integer.MAX_VALUE) p.bottomClip -= verticalShrink;
            }
        }
        trimHistory(history, cw, ch);
    }

    void scroll(int top, int bottom, int delta, int history, boolean fullPageUp, float cw, float ch) {
        if (placements.isEmpty() || delta == 0 || top >= bottom) return;
        for (Placement p : placements) {
            if (p.virtual || p.parent != null) continue;
            Geometry g = p.geometry(cw, ch);
            float imageTop = Math.max(p.topClip, p.row + g.y);
            float imageBottom = Math.min(p.bottomClip, p.row + g.y + g.height);
            if (!fullPageUp && (imageTop < top || imageBottom > bottom)) continue;
            p.row += delta;
            if (p.topClip != Integer.MIN_VALUE) p.topClip += delta;
            if (p.bottomClip != Integer.MAX_VALUE) p.bottomClip += delta;
            if (!fullPageUp) {
                p.topClip = Math.max(top, p.topClip);
                p.bottomClip = Math.min(bottom, p.bottomClip);
            }
        }
        trimHistory(history, cw, ch);
    }

    private void trimHistory(int history, float cw, float ch) {
        removePlacements(p -> {
            if (p.virtual || p.parent != null) return false;
            Geometry g = p.geometry(cw, ch);
            return Math.min(p.bottomClip, p.row + g.y + g.height) <= Math.max(p.row + g.y, Math.max(-history, p.topClip));
        });
    }

    public static boolean isPlaceholder(int codePoint) { return codePoint == PLACEHOLDER; }

    public void prepareViewport(TerminalBuffer buffer, int firstRow, int endRow, int columns, float cw, float ch) {
        virtualOrigins.clear();
        if (placements.stream().noneMatch(p -> p.parent != null && p.parent.virtual)) return;
        for (int row = firstRow; row < endRow; row++) {
            TerminalRow line = buffer.allocateFullLineIfNecessary(buffer.externalToInternalRow(row));
            if (line.hasImagePlaceholders()) appendPlaceholders(null, line, row, columns, cw, ch);
        }
    }

    private Origin origin(Placement placement) {
        if (placement.virtual) return virtualOrigins.get(placement);
        if (placement.parent == null) return new Origin(placement.column, placement.row);
        Origin anchor = origin(placement.parent);
        return anchor == null ? null : new Origin(anchor.column + placement.parentX, anchor.row + placement.parentY);
    }

    public List<Tile> tilesForRow(TerminalRow line, int row, int columns, float cw, float ch) {
        if (placements.isEmpty()) return Collections.emptyList();
        List<Tile> tiles = new ArrayList<>();
        for (Placement p : placements) {
            if (p.virtual || row < p.topClip || row >= p.bottomClip) continue;
            Origin origin = origin(p);
            if (origin != null) {
                Geometry g = p.geometry(cw, ch);
                addClipped(tiles, p, g, origin.column, origin.row, 0, row, columns, row + 1, p.z);
            }
        }
        if (line.hasImagePlaceholders()) appendPlaceholders(tiles, line, row, columns, cw, ch);
        tiles.sort(Z_ORDER);
        return tiles;
    }

    private void appendPlaceholders(List<Tile> tiles, TerminalRow line, int row, int columns, float cw, float ch) {
        // Each run samples one continuous rectangle from the virtual placement.
        int lastId = -1, lastPlacement = -1, lastRow = -1, lastCol = -1, lastHigh = 0, run = 0;
        char[] text = line.mText;
        int textLength = line.getSpaceUsed(), index = 0;
        for (int col = 0; col <= columns;) {
            int cp = col < columns && index < textLength ? Character.codePointAt(text, index, textLength) : ' ';
            int colWidth = Math.max(1, WcWidth.width(cp));
            int id = -1, placement = -1, r = -1, c = -1, high = -1;
            if (col < columns && index < textLength) {
                index += Character.charCount(cp);
                if (cp == PLACEHOLDER) {
                    id = colorId(TextStyle.decodeForeColor(line.getStyle(col)));
                    placement = colorId(line.getUnderlineColor(col));
                }
                int mark = 0;
                while (index < textLength && WcWidth.width(text, index) <= 0) {
                    int combining = Character.codePointAt(text, index, textLength);
                    if (cp == PLACEHOLDER) {
                        if (mark == 0) r = KittyPlaceholders.mark(combining);
                        else if (mark == 1) c = KittyPlaceholders.mark(combining);
                        else if (mark == 2) high = KittyPlaceholders.mark(combining);
                    }
                    mark++;
                    index += Character.charCount(combining);
                }
            }
            if (high > 255) high = -1;
            boolean extendsRun = run > 0 && id == lastId && placement == lastPlacement
                && (r < 0 || r == lastRow) && (c < 0 || c == lastCol + 1) && (high < 0 || high == lastHigh);
            if (extendsRun) {
                r = lastRow;
                c = lastCol + 1;
                high = lastHigh;
                run++;
            } else {
                if (run > 0) {
                    long imageId = (long) lastHigh << 24 | lastId;
                    Placement prototype = virtualPlacement(imageId, lastPlacement);
                    if (prototype != null) {
                        Geometry g = prototype.geometry(cw, ch);
                        int left = col - run, startCol = lastCol - run + 1;
                        if (tiles != null) {
                            addClipped(tiles, prototype, g, left - startCol, row - lastRow, left, row,
                                left + run, row + 1, -1);
                        } else if (left - startCol + g.x + g.width > left && left - startCol + g.x < left + run
                            && g.y + g.height > lastRow && g.y < lastRow + 1) {
                            virtualOrigins.merge(prototype, new Origin(left, row),
                                (a, b) -> new Origin(Math.min(a.column, b.column), Math.min(a.row, b.row)));
                        }
                    }
                }
                run = cp == PLACEHOLDER ? 1 : 0;
                r = Math.max(0, r);
                c = Math.max(0, c);
                high = high >= 0 && high <= 255 ? high : 0;
            }
            lastId = id;
            lastPlacement = placement;
            lastRow = r;
            lastCol = c;
            lastHigh = high;
            col += colWidth;
        }
    }

    private Placement virtualPlacement(long image, int placement) {
        for (Placement p : placements) {
            if (p.virtual && p.image == image && (placement == 0 || placement == p.id)) return p;
        }
        return null;
    }

    private static int colorId(int color) {
        if ((color & 0xff000000) == 0xff000000) return color & 0x00ffffff;
        return color >= 0 && color < 256 ? color : 0;
    }

    private void addClipped(List<Tile> tiles, Placement p, Geometry g, float originX, float originY,
                            int left, int top, int right, int bottom, int z) {
        float x = originX + g.x, y = originY + g.y;
        float x1 = Math.max(left, x), y1 = Math.max(top, y);
        float x2 = Math.min(right, x + g.width), y2 = Math.min(bottom, y + g.height);
        if (x1 >= x2 || y1 >= y2) return;
        float scaleX = p.sourceWidth / g.width, scaleY = p.sourceHeight / g.height;
        Image image = images.get(p.image);
        tiles.add(new Tile(image.current(), image.id, z, p.sourceX + (x1 - x) * scaleX,
            p.sourceY + (y1 - y) * scaleY, (x2 - x1) * scaleX, (y2 - y1) * scaleY,
            x1, y1, x2 - x1, y2 - y1));
    }
}
