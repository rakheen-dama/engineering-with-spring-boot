package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Of a photo's file, what makes the picture: this is all that ffmpeg gets. The rest it would read as well, with no end of time if
 * somebody has put hundreds of thousands of words there, and carry some of it into what is published.
 */
final class Parts {

    private final ByteBuffer file;
    private final List<int[]> kept = new ArrayList<>();               // from, to
    private byte[] begin = {};

    Parts(ByteBuffer file) {
        this.file = file;
    }

    void keep(int from, int to) {
        if (!kept.isEmpty() && kept.getLast()[1] == from) {
            kept.getLast()[1] = to;
        } else {
            kept.add(new int[] {from, to});
        }
    }

    /** Something of our own, before all of them. */
    void beginWith(byte[] bytes) {
        begin = bytes;
    }

    int size() {
        return kept.stream().mapToInt(part -> part[1] - part[0]).sum();
    }

    void write(Path to) throws IOException {
        try (var out = new BufferedOutputStream(Files.newOutputStream(to))) {
            out.write(begin);
            for (var part : kept) {
                out.write(file.array(), file.arrayOffset() + part[0], part[1] - part[0]);
            }
        }
    }
}
