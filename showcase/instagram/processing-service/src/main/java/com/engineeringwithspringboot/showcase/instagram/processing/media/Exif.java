package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Of all that a camera writes down, how it was held (Exif 3.0, 4.6.5: a TIFF file within the file). Where, nobody here asks. */
final class Exif {

    private static final int ORIENTATION = 0x0112;
    private static final int SHORT = 3;

    private Exif() {
    }

    /** 1 to 8; 1 also when it doesn't say, or says it in a way that can't be read: that is no reason to refuse a photo. */
    static int orientation(ByteBuffer tiff) {
        try {
            tiff.order(tiff.get(0) == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
            if (tiff.getShort(2) != 42) {
                return 1;
            }
            int at = tiff.getInt(4);
            int entries = Short.toUnsignedInt(tiff.getShort(at));
            for (int i = 0; i < entries; i++) {
                int entry = at + 2 + 12 * i;
                if (tiff.getShort(entry) == ORIENTATION && tiff.getShort(entry + 2) == SHORT) {
                    int value = tiff.getShort(entry + 8);
                    return value >= 1 && value <= 8 ? value : 1;
                }
            }
        } catch (IndexOutOfBoundsException e) {
            // it points to somewhere outside
        }
        return 1;
    }
}
