package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.ByteBuffer;
import java.util.Set;

/** A JPEG file is a row of segments, each after a marker (ITU-T T.81, annex B). The picture itself comes between two of them. */
final class JpegFile {

    private static final int START_OF_SCAN = 0xda;
    private static final int END = 0xd9;
    private static final int EXIF_OR_XMP = 0xe1;
    private static final int PROFILE = 0xe2;

    /** A progressive photo has about ten. Each makes a decoder go over the whole picture again, for as little as a hundred bytes. */
    private static final int MOST_SCANS = 200;
    /** Besides the scans and the one frame header: tables for both, the number of rows, and how Adobe's programs mixed the colours. */
    private static final Set<Integer> NEEDED = Set.of(0xc4, 0xdb, 0xdd, 0xdc, 0xee);

    private JpegFile() {
    }

    static Photo read(ByteBuffer file) {
        int width = 0;
        int height = 0;
        int orientation = 0;
        boolean wide = false;
        int scans = 0;
        var parts = new Parts(file);
        parts.keep(0, 2);
        file.position(2);
        while (true) {
            int begin = file.position();
            int marker = marker(file);
            if (marker == END) {
                parts.keep(begin, file.position());
                break;
            }
            var segment = segment(file);
            if (marker >= 0xc0 && marker <= 0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) {
                if (marker > 0xc2 || segment.get() != 8) {                   // without loss, or arithmetic, or 12 bits: nobody's photo
                    throw new Unusable(Reason.NOT_A_PHOTO);
                }
                if (width != 0) {                                             // there is one in a photo, and a decoder begins afresh at each
                    throw new Unusable(Reason.DAMAGED);
                }
                height = Short.toUnsignedInt(segment.getShort());
                width = Short.toUnsignedInt(segment.getShort());
                Photo.checkSize(width, height);
                parts.keep(begin, file.position());
            } else if (marker == EXIF_OR_XMP && orientation == 0 && begins(segment, "Exif\0\0")) {
                orientation = Exif.orientation(segment.slice());
            } else if (marker == PROFILE && begins(segment, "ICC_PROFILE\0") && segment.remaining() > 2 && segment.get() == 1) {
                segment.get();                                               // the first part of so many: what we look for is in it
                wide = Profile.isDisplayP3(segment.slice());
            } else if (marker == START_OF_SCAN) {
                if (width == 0) {
                    throw new Unusable(Reason.NOT_A_PHOTO);
                }
                if (++scans > MOST_SCANS) {
                    throw new Unusable(Reason.TOO_DEMANDING);
                }
                skipPicture(file);
                parts.keep(begin, file.position());
            } else if (NEEDED.contains(marker)) {
                parts.keep(begin, file.position());
            }
        }
        if (width == 0) {
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        return new Photo(Format.JPEG, width, height, Math.max(1, orientation), false, false, wide, parts);
    }

    private static int marker(ByteBuffer file) {
        if (file.get() != (byte) 0xff) {
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        int marker = 0xff;
        while (marker == 0xff) {                                             // there may be several before a marker
            marker = Byte.toUnsignedInt(file.get());
        }
        if (marker < 0xc0) {                                                 // no such thing: it only began like one
            throw new Unusable(Reason.NOT_A_PHOTO);
        }
        return marker;
    }

    private static ByteBuffer segment(ByteBuffer file) {
        int length = Short.toUnsignedInt(file.getShort()) - 2;
        var segment = file.slice(file.position(), length);
        file.position(file.position() + length);
        return segment;
    }

    /** To the next marker. In the picture 0xff is followed by a 0, or by a mark for starting afresh. */
    private static void skipPicture(ByteBuffer file) {
        while (true) {
            if (file.get() == (byte) 0xff) {
                int next = Byte.toUnsignedInt(file.get(file.position()));
                if (next != 0 && next != 0xff && (next < 0xd0 || next > 0xd7)) {
                    file.position(file.position() - 1);
                    return;
                }
            }
        }
    }

    /** And then stands after it. */
    static boolean begins(ByteBuffer bytes, String text) {
        if (bytes.remaining() < text.length()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (bytes.get(bytes.position() + i) != (byte) text.charAt(i)) {
                return false;
            }
        }
        bytes.position(bytes.position() + text.length());
        return true;
    }
}
