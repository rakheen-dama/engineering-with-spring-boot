package com.engineeringwithspringboot.showcase.youtube.processing.media;

import com.engineeringwithspringboot.showcase.youtube.processing.support.OurFault;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Whether a file came out whole. ffmpeg's HLS writer doesn't say when the disk was full: it ends with 0, and the file stops
 * somewhere. Published, such a piece would stay broken for good.
 */
final class Whole {

    private Whole() {
    }

    /** An MP4 file is a row of boxes that begin with their length: the last one has to end where the file ends. */
    static void mp4(Path file) {
        try (var in = FileChannel.open(file)) {
            long at = 0;
            var head = ByteBuffer.allocate(8);
            while (at + 8 <= in.size() && in.read(head.clear(), at) == 8) {
                long length = Integer.toUnsignedLong(head.getInt(0));
                if (length < 8) {
                    break;
                }
                at += length;
            }
            if (at == 0 || at != in.size()) {
                throw cutShort();
            }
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
