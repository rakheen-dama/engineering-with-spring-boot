package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** A PNG file is a row of chunks: length, name, content, checksum (W3C's PNG specification, 5.3). */
final class PngFile {

    private static final int HEADER = 0x49484452;            // IHDR
    private static final int TRANSPARENT = 0x74524e53;       // tRNS
    private static final int EXIF = 0x65584966;              // eXIf
    private static final int PROFILE = 0x69434350;           // iCCP
    private static final int PALETTE = 0x504c5445;           // PLTE
    private static final int PICTURE = 0x49444154;           // IDAT
    private static final int END = 0x49454e44;               // IEND
    /** So many bytes more than the picture has are nobody's trouble. */
    private static final int SPARE = 16_000_000;
    /** More than an iPhone's whole profile. Nobody has to unpack more, whatever the file says. */
    private static final int ENOUGH = 4096;

    private PngFile() {
    }

    static Photo read(ByteBuffer file) {
        file.position(8);
        var header = chunk(file, file.getInt(), file.getInt() == HEADER);
        int width = header.getInt();
        int height = header.getInt();
        Photo.checkSize(width, height);
        int depth = header.get();
        int colours = header.get();
        boolean transparent = (colours & 4) != 0;
        int orientation = 1;
        boolean wide = false;
        var parts = new Parts(file);
        parts.keep(0, file.position());
        long left = (long) height * (1 + ((long) width * depth * samples(colours) + 7) / 8) + SPARE;
        try (var unpacking = new Inflater()) {
            while (true) {
                int begin = file.position();
                int length = file.getInt();
                int name = file.getInt();
                var chunk = chunk(file, length, true);
                switch (name) {
                    case TRANSPARENT -> {
                        transparent = true;
                        parts.keep(begin, file.position());
                    }
                    case PALETTE -> parts.keep(begin, file.position());
                    case PICTURE -> {
                        parts.keep(begin, file.position());
                        left = unpack(unpacking, chunk, left);
                    }
                    case EXIF -> orientation = Exif.orientation(chunk);
                    case PROFILE -> wide = Profile.isDisplayP3(unpacked(chunk));
                    case END -> {
                        parts.keep(begin, file.position());
                        return new Photo(Format.PNG, width, height, orientation, transparent, depth == 16, wide, parts);
                    }
                    default -> {
                        // something nobody has to know
                    }
                }
            }
        }
    }

    private static int samples(int colours) {
        return switch (colours) {
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> 1;
        };
    }

    /**
     * ffmpeg unpacks all there is, also after the picture's last row, and a kilobyte of file can be a megabyte of it. So it is
     * counted here first, which takes a third of a second for the largest picture.
     */
    private static long unpack(Inflater unpacking, ByteBuffer chunk, long most) {
        long left = most;
        unpacking.setInput(chunk);
        var some = new byte[65_536];
        try {
            while (!unpacking.finished() && !unpacking.needsInput() && !unpacking.needsDictionary()) {
                left -= unpacking.inflate(some);
                if (left < 0) {
                    throw new Unusable(Reason.TOO_DEMANDING);
                }
            }
        } catch (DataFormatException e) {
            throw new Unusable(Reason.DAMAGED);
        }
        return left;
    }

    private static ByteBuffer chunk(ByteBuffer file, int length, boolean expected) {
        if (!expected || length < 0) {
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        var chunk = file.slice(file.position(), length);
        file.position(file.position() + length + 4);
        return chunk;
    }

    /** After a name of up to 79 letters, a 0 and the way it is packed, of which there is one. */
    private static ByteBuffer unpacked(ByteBuffer chunk) {
        while (chunk.hasRemaining() && chunk.get() != 0) {
            // the name
        }
        var profile = new byte[ENOUGH];
        int size = 0;
        try (var inflater = new Inflater()) {
            inflater.setInput(chunk.hasRemaining() ? chunk.position(chunk.position() + 1) : chunk);
            for (int n = 1; n > 0 && size < ENOUGH; size += n) {
                n = inflater.inflate(profile, size, ENOUGH - size);
            }
        } catch (DataFormatException e) {
            // then it has none
        }
        return ByteBuffer.wrap(profile, 0, size).slice();
    }
}
