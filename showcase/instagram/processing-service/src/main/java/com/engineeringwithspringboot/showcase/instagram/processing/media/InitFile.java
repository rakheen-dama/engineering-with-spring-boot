package com.engineeringwithspringboot.showcase.instagram.processing.media;

import com.engineeringwithspringboot.showcase.instagram.processing.support.OurFault;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What a player reads before any piece. ffmpeg signs it with its name and version in a {@code udta} box of its own, and its HLS
 * writer can't be told not to. Nothing in this file says where in it something else is, so the box can simply go.
 */
final class InitFile {

    private static final int MOOV = 0x6d6f6f76;
    private static final int UDTA = 0x75647461;

    private InitFile() {
    }

    /** {@code file}: a whole one ({@link Whole#mp4}). */
    static void removeSignature(Path file) {
        try {
            Files.write(file, without(Files.readAllBytes(file)));
        } catch (IOException e) {
            throw new OurFault("can't write a file on our own disk: " + e);
        }
    }

    private static byte[] without(byte[] file) {
        var in = ByteBuffer.wrap(file);
        var out = ByteBuffer.allocate(file.length);
        while (in.hasRemaining()) {
            var box = box(in);
            if (box.getInt(4) != MOOV) {
                out.put(box);
                continue;
            }
            int begin = out.position();
            out.putLong(box.getLong());
            while (box.hasRemaining()) {
                var inner = box(box);
                if (inner.getInt(4) != UDTA) {
                    out.put(inner);
                }
            }
            out.putInt(begin, out.position() - begin);
        }
        var all = new byte[out.position()];
        out.get(0, all);
        return all;
    }

    private static ByteBuffer box(ByteBuffer in) {
        var box = in.slice(in.position(), in.getInt(in.position()));
        in.position(in.position() + box.capacity());
        return box;
    }
}
