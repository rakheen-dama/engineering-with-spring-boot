package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.List;

/**
 * What a process says about its troubles: its last words, and of everything before them the lines that matter. The cause comes first,
 * and then whoever depended on it has its say, which can be a lot.
 */
final class Said {

    private static final int LAST = 2000;
    private static final int LINE = 500;
    private static final int MOST_LINES = 20;

    private Said() {
    }

    /** After a kill, as far as it got: Java may close the pipe while this reads. {@code matters}: words of the lines to keep. */
    static String read(InputStream in, List<String> matters) {
        var before = new StringBuilder();
        var last = new ArrayDeque<String>();
        int lines = 0;
        int size = 0;
        var line = new StringBuilder();
        try (var bytes = new BufferedInputStream(in)) {
            for (int c; (c = bytes.read()) >= 0; ) {
                line.append((char) c);
                if (c == '\n') {
                    last.add(line.toString());
                    size += line.length();
                    line.setLength(0);
                } else if (line.length() == 2 * LINE) {
                    line.delete(0, LINE);                       // what a line is about is at its end
                }
                while (size > LAST) {
                    var gone = last.remove();
                    size -= gone.length();
                    if (lines < MOST_LINES && matters.stream().anyMatch(gone::contains)) {
                        before.append(gone);
                        lines++;
                    }
                }
            }
        } catch (IOException e) {
            // it has been killed
        }
        return before + String.join("", last) + line;
    }
}
