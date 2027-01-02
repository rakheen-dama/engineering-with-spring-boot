package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

/**
 * Whether a file came out whole, and with something in it. ffmpeg's HLS writer doesn't say when the disk was full: it ends with
 * 0, and the file stops somewhere. Nor does it say when it had nothing to write. Published, such a piece would stay broken for
 * good.
 */
final class Whole {

    private static final int MOOF = 0x6d6f6f66;
    private static final int TRAF = 0x74726166;
    private static final int TRUN = 0x7472756e;
    private static final int MDAT = 0x6d646174;

    private Whole() {
    }

    /**
     * An MP4 file is a row of boxes that begin with their length: the last one has to end where the file ends. And after a list
     * of pictures there have to be the pictures: the file may stop right between the two.
     *
     * @return how many pictures, or packets of sound, are in it
     */
    static long mp4(Path file) {
        try (var in = FileChannel.open(file)) {
            long at = 0;
            long samples = 0;
            boolean announced = false;
            var head = ByteBuffer.allocate(8);
            while (at + 8 <= in.size() && in.read(head.clear(), at) == 8) {
                long length = Integer.toUnsignedLong(head.getInt(0));
                if (length < 8) {
                    break;
                }
                int type = head.getInt(4);
                announced = type == MOOF || announced && (type != MDAT || length == 8);
                if (type == MOOF && at + length <= in.size() && length <= Limits.MB) {
                    var box = ByteBuffer.allocate((int) length);
                    while (box.hasRemaining() && in.read(box, at + box.position()) > 0) {
                        // all of it
                    }
                    samples += samples(box.position(8).slice());
                }
                at += length;
            }
            if (at == 0 || at != in.size() || announced) {
                throw cutShort();
            }
            return samples;
        } catch (IOException e) {
            throw cutShort();
        }
    }

    /** A {@code moof} lists what is in the {@code mdat} after it, in {@code trun}s: version and flags, how many, and each one's. */
    private static long samples(ByteBuffer boxes) {
        long samples = 0;
        int at = 0;
        while (at + 8 <= boxes.limit()) {
            int length = boxes.getInt(at);
            if (length < 8 || length > boxes.limit() - at) {
                break;
            }
            int type = boxes.getInt(at + 4);
            if (type == TRAF) {
                samples += samples(boxes.slice(at + 8, length - 8));
            } else if (type == TRUN && length >= 16) {
                samples += Integer.toUnsignedLong(boxes.getInt(at + 12));
            }
            at += length;
        }
        return samples;
    }

    /** A JPEG ends with a mark of its own. @return whether there is one at all */
    static boolean jpeg(Path file) {
        try (var in = FileChannel.open(file)) {
            if (in.size() == 0) {
                return false;
            }
            var end = ByteBuffer.allocate(2);
            if (in.size() < 4 || in.read(end, in.size() - 2) != 2 || end.getShort(0) != (short) 0xffd9) {
                throw cutShort();
            }
            return true;
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException e) {
            throw cutShort();
        }
    }

    /** A WebP file says at its begin how long it is. @return whether there is one at all */
    static boolean webp(Path file) {
        try (var in = FileChannel.open(file)) {
            if (in.size() == 0) {
                return false;
            }
            var length = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
            if (in.read(length, 4) != 4 || Integer.toUnsignedLong(length.getInt(0)) + 8 != in.size()) {
                throw cutShort();
            }
            return true;
        } catch (NoSuchFileException e) {
            return false;
        } catch (IOException e) {
            throw cutShort();
        }
    }

    static void playlist(Path file) {
        try {
            if (!Files.readString(file).endsWith("#EXT-X-ENDLIST\n")) {
                throw cutShort();
            }
        } catch (IOException e) {
            throw cutShort();
        }
    }

    private static OurFault cutShort() {
        return new OurFault("a file wasn't written to its end");
    }
}
