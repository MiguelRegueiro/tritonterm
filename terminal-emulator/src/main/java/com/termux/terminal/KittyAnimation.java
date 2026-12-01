package com.termux.terminal;

import java.util.ArrayList;
import java.util.Arrays;

/** Stores composited frames and implements Kitty's one-based frame addressing and timing. */
final class KittyAnimation {
    private static final int FRAME_LIMIT = 1024;

    private record Frame(KittyImage pixels, int gap) {}

    private final ArrayList<Frame> frames = new ArrayList<>();
    private int current;
    private int state = 1;
    private long deadline = Long.MAX_VALUE;
    private long loopLimit, loops;

    KittyAnimation(KittyImage root) {
        frames.add(new Frame(root, 0));
    }

    KittyImage current() { return frames.get(current).pixels; }

    int size() { return frames.size(); }

    long retainedBytes() {
        long size = 0;
        for (Frame frame : frames) size += frame.pixels.retainedBytes();
        return size;
    }

    private Frame frame(int index) {
        if (index < 1 || index > frames.size()) throw new IndexOutOfBoundsException("Frame not found");
        return frames.get(index - 1);
    }

    void upload(KittyImage pixels, int target, int base, int x, int y, int background, boolean overwrite, int gap) {
        if (pixels.indexed() || frame(1).pixels.indexed()) throw new IllegalArgumentException("Indexed frames are unsupported");
        if (target == 0 && frames.size() >= FRAME_LIMIT) throw new IllegalStateException("Frame limit reached");
        KittyImage root = frame(1).pixels;
        checkRect(root, x, y, pixels.width, pixels.height);
        Frame previous = target != 0 ? frame(target) : base != 0 ? frame(base) : null;
        int[] canvas = previous == null ? new int[root.width * root.height] : previous.pixels.argb().clone();
        if (previous == null && background != 0) Arrays.fill(canvas, background);
        blend(canvas, root.width, x, y, pixels, 0, 0, pixels.width, pixels.height, overwrite);
        Frame added = new Frame(new KittyImage(root.width, root.height, canvas),
            gap != 0 ? gap : target == 0 ? 0 : previous.gap);
        if (target == 0) frames.add(added);
        else frames.set(target - 1, added);
        wake();
    }

    void compose(int source, int destination, int sx, int sy, int dx, int dy, int width, int height, boolean overwrite) {
        KittyImage from = frame(source).pixels;
        Frame dest = frame(destination);
        if (from.indexed() || dest.pixels.indexed()) throw new IllegalArgumentException("Indexed frames are unsupported");
        if (width == 0) width = from.width;
        if (height == 0) height = from.height;
        checkRect(from, sx, sy, width, height);
        checkRect(dest.pixels, dx, dy, width, height);
        if (source == destination && sx < dx + width && dx < sx + width && sy < dy + height && dy < sy + height) {
            throw new IllegalArgumentException("Overlapping rectangles");
        }
        int[] canvas = dest.pixels.argb().clone();
        blend(canvas, dest.pixels.width, dx, dy, from, sx, sy, width, height, overwrite);
        frames.set(destination - 1, new Frame(new KittyImage(dest.pixels.width, dest.pixels.height, canvas), dest.gap));
    }

    private static void checkRect(KittyImage image, int x, int y, int width, int height) {
        if (width > image.width - x || height > image.height - y) {
            throw new IllegalArgumentException("Frame rectangle outside image");
        }
    }

    private static void blend(int[] destination, int stride, int dx, int dy, KittyImage src,
                              int sx, int sy, int w, int h, boolean overwrite) {
        int[] source = src.argb();
        for (int row = 0; row < h; row++) {
            int from = (sy + row) * src.width + sx, to = (dy + row) * stride + dx;
            if (overwrite) System.arraycopy(source, from, destination, to, w);
            else for (int col = 0; col < w; col++) destination[to + col] = over(source[from + col], destination[to + col]);
        }
    }

    private static int over(int front, int back) {
        int a = front >>> 24, b = back >>> 24;
        if (a == 255 || b == 0) return front;
        if (a == 0) return back;
        int backWeight = b * (255 - a), frontWeight = a * 255;
        int sum = frontWeight + backWeight;
        int red = channel(front, back, 16, frontWeight, backWeight, sum);
        int green = channel(front, back, 8, frontWeight, backWeight, sum);
        int blue = channel(front, back, 0, frontWeight, backWeight, sum);
        return ((sum + 127) / 255 << 24) | (red << 16) | (green << 8) | blue;
    }

    private static int channel(int a, int b, int shift, int aw, int bw, int sum) {
        return (((a >>> shift & 255) * aw) + ((b >>> shift & 255) * bw) + sum / 2) / sum;
    }

    void control(int frame, int gapFrame, int gap, int mode, long loopCount) {
        if (mode > 3) throw new IllegalArgumentException("Invalid animation state");
        if (gapFrame > 0) frame(gapFrame);
        if (frame > 0) frame(frame);
        if (frame > 0) current = frame - 1;
        if (gapFrame > 0 && gap != 0) frames.set(gapFrame - 1, new Frame(frame(gapFrame).pixels, gap));
        if (loopCount > 0) loopLimit = loopCount - 1;
        if (mode != 0) state = mode;
        if (state == 1) loops = 0;
        wake();
    }

    void delete(int index) {
        frame(index);
        frames.remove(index - 1);
        if (current >= index) current--;
        else if (current >= frames.size()) current = 0;
        wake();
    }

    private void wake() { deadline = Long.MAX_VALUE; }

    long update(long now) {
        if (state == 1 || frames.size() < 2) return Long.MAX_VALUE;
        if (deadline == Long.MAX_VALUE) deadline = now + Math.max(0, frames.get(current).gap);
        for (int attempt = 0; attempt < frames.size() && deadline <= now; attempt++) {
            if (current + 1 == frames.size()) {
                if (state == 2) return Long.MAX_VALUE;
                if (loopLimit != 0 && loops >= loopLimit) {
                    state = 1;
                    return Long.MAX_VALUE;
                }
                loops++;
                current = 0;
            } else {
                current++;
            }
            deadline += Math.max(0, frames.get(current).gap);
        }
        if (deadline <= now && frames.stream().noneMatch(frame -> frame.gap > 0)) return Long.MAX_VALUE;
        return Math.max(16, deadline - now);
    }
}
