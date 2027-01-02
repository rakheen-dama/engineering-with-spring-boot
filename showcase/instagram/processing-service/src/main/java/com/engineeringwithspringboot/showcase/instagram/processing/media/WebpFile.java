package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** A WebP file is a RIFF file: a row of chunks, each with a name and a length (RFC 9649). */
final class WebpFile {

    private static final int ANIMATED = 0x02;
    private static final int TRANSPARENT = 0x10;

    private WebpFile() {
    }

    static Photo read(ByteBuffer file) {
        file.order(ByteOrder.LITTLE_ENDIAN).position(4);
        long end = 8 + Integer.toUnsignedLong(file.getInt());
        int width = 0;
        int height = 0;
        int orientation = 1;
        boolean transparent = false;
        boolean wide = false;
        var parts = new Parts(file);
        boolean separate = false;                               // what is transparent has a chunk of its own
        file.position(12);
        while (file.position() + 8 <= Math.min(end, file.limit())) {
            int begin = file.position();
            var name = name(file);
            int length = file.getInt();
            var chunk = file.slice(file.position(), Math.min(length, file.remaining())).order(ByteOrder.LITTLE_ENDIAN);
            if (width != 0 && name.startsWith("VP8")) {
                name = "";                                      // a second picture: nobody would show it
            }
            switch (name) {
                case "VP8X" -> {
                    if ((chunk.get(0) & ANIMATED) != 0) {
                        throw new Unusable(Reason.NOT_A_PHOTO);
                    }
                    transparent = (chunk.get(0) & TRANSPARENT) != 0;
                }
                case "ALPH" -> {
                    if (width == 0 && !separate) {
                        separate = true;
                        parts.keep(begin, next(file, length));
                    }
                }
                case "VP8 " -> {                                // three bytes, three more that are always the same, width and height
                    width = chunk.getShort(6) & 0x3fff;
                    height = chunk.getShort(8) & 0x3fff;
                    Photo.checkSize(width, height);
                    parts.keep(begin, next(file, length));
                }
                case "VP8L" -> {
                    int bits = chunk.getInt(1);
                    width = (bits & 0x3fff) + 1;
                    height = (bits >>> 14 & 0x3fff) + 1;
                    transparent |= (bits >>> 28 & 1) != 0;
                    Photo.checkSize(width, height);
                    parts.keep(begin, next(file, length));
                }
                case "EXIF" -> {
                    JpegFile.begins(chunk, "Exif\0\0");            // some write it as in a JPEG
                    orientation = Exif.orientation(chunk.slice());
                }
                case "ICCP" -> wide = Profile.isDisplayP3(chunk);
                default -> {
                    // XMP, or what nobody knows
                }
            }
            file.position(next(file, length));
        }
        if (end > file.limit()) {
            throw new Unusable(Reason.DAMAGED);
        }
        if (width == 0) {
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        parts.beginWith(header(width, height, separate, parts.size()));
        return new Photo(Format.WEBP, width, height, orientation, transparent, false, wide, parts);
    }

    /** Chunks are followed by a 0 where their length is odd; some leave it out at the file's end. */
    private static int next(ByteBuffer file, int length) {
        return Math.min(Math.addExact(file.position(), Math.addExact(length, length & 1)), Math.max(file.limit(), Math.addExact(file.position(), length)));
    }

    /** As of a file that has only the picture; with VP8X before it, if there is more than one chunk. */
    private static byte[] header(int width, int height, boolean separate, int size) {
        var header = ByteBuffer.allocate(separate ? 30 : 12).order(ByteOrder.LITTLE_ENDIAN).put(ascii("RIFF"))
                .putInt(size + (separate ? 22 : 4)).put(ascii("WEBP"));
        if (separate) {
            header.put(ascii("VP8X")).putInt(10).putInt(TRANSPARENT);
            for (int side : new int[] {width - 1, height - 1}) {
                header.putShort((short) side).put((byte) (side >> 16));
            }
        }
        return header.array();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    private static String name(ByteBuffer file) {
        var name = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            name.append((char) file.get());
        }
        return name.toString();
    }
}
