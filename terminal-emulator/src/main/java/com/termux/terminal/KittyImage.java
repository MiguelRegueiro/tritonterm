package com.termux.terminal;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** One immutable frame in sRGB, or palette indexes resolved when the terminal colors change. */
public final class KittyImage {
    static final int MAX_BYTES = 32 * 1024 * 1024;
    private static final int MAX_DIMENSION = 10_000;

    public final int width, height;
    private final int[] argb;
    private final byte[] indexes;
    private final int stride;

    KittyImage(int width, int height, int[] argb) {
        this(width, height, argb, null, 0);
    }

    private KittyImage(int width, int height, int[] argb, byte[] indexes, int stride) {
        this.width = width;
        this.height = height;
        this.argb = argb;
        this.indexes = indexes;
        this.stride = stride;
    }

    public boolean indexed() { return indexes != null; }

    int[] argb() { return argb; }

    public Bitmap createBitmap(int[] palette) {
        return Bitmap.createBitmap(colors(palette), width, height, Bitmap.Config.ARGB_8888);
    }

    /** Returns the palette entries used by this image, in the order encoded by Kitty. */
    private int[] colors(int[] palette) {
        if (indexes == null) return argb;
        int[] pixels = new int[width * height];
        for (int i = 0, offset = 0; i < pixels.length; i++, offset += stride) {
            int index = indexes[offset] & 255;
            int color = switch (index) {
                case 248, 251 -> palette[TextStyle.COLOR_INDEX_BACKGROUND];
                case 252 -> palette[TextStyle.COLOR_INDEX_CURSOR];
                case 249, 250, 253, 254, 255 -> palette[TextStyle.COLOR_INDEX_FOREGROUND];
                default -> palette[index];
            };
            int alpha = stride == 2 ? indexes[offset + 1] & 255 : 255;
            pixels[i] = (color & 0x00ffffff) | (alpha << 24);
        }
        return pixels;
    }

    long retainedBytes() {
        // Budget for the decoded data and the renderer's ARGB bitmap together.
        return (long) width * height * 8 + (indexes == null ? 0 : indexes.length);
    }

    static KittyImage decode(byte[] input, int format, int width, int height, boolean compressed, long size)
        throws IOException {
        int channels = switch (format) {
            case 8 -> 1;
            case 16 -> 2;
            case 24 -> 3;
            case 32 -> 4;
            case 100 -> 0;
            default -> throw new IOException("Unsupported pixel format");
        };
        if (format == 100) {
            if (compressed && (size <= 0 || size > MAX_BYTES)) throw new IOException("Invalid PNG size");
            return decodePng(compressed ? inflate(input, (int) size) : input);
        }
        int count = pixelCount(width, height);
        int expected = count * channels;
        byte[] raw = compressed ? inflate(input, expected) : input;
        if (raw.length != expected) throw new IOException("Wrong pixel data size");
        if (channels <= 2) return new KittyImage(width, height, null, raw, channels);
        int[] pixels = new int[count];
        for (int i = 0, pos = 0; i < count; i++) {
            int rgb = ((raw[pos++] & 255) << 16) | ((raw[pos++] & 255) << 8) | (raw[pos++] & 255);
            int alpha = channels == 4 ? raw[pos++] & 255 : 255;
            pixels[i] = rgb | (alpha << 24);
        }
        return new KittyImage(width, height, pixels);
    }

    private static int pixelCount(int width, int height) throws IOException {
        long count = (long) width * height;
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION || count > MAX_BYTES / 4) {
            throw new IOException("Invalid or oversized image dimensions");
        }
        return (int) count;
    }

    private static KittyImage decodePng(byte[] bytes) throws IOException {
        if (bytes.length < 24 || bytes[0] != (byte) 0x89 || bytes[1] != 'P' || bytes[2] != 'N'
            || bytes[3] != 'G' || bytes[4] != 13 || bytes[5] != 10 || bytes[6] != 26 || bytes[7] != 10) {
            throw new IOException("Expected a PNG image");
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        int width = options.outWidth, height = options.outHeight;
        int count = pixelCount(width, height);
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB);
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (bitmap == null) throw new IOException("Invalid PNG");
        try {
            int[] pixels = new int[count];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            return new KittyImage(width, height, pixels);
        } finally {
            bitmap.recycle();
        }
    }

    private static byte[] inflate(byte[] input, int expected) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(input);
            ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(expected, 8192));
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0 && !inflater.finished()) throw new IOException("Incomplete compressed image");
                if (count > expected - output.size()) throw new IOException("Image exceeds declared size");
                output.write(buffer, 0, count);
            }
            if (output.size() != expected || inflater.getRemaining() != 0) throw new IOException("Wrong decompressed size");
            return output.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("Invalid compressed image");
        } finally {
            inflater.end();
        }
    }
}
