package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * The packet of a stream that is shown or heard last: from when, and for how long, in microseconds. From ffprobe's list, a line
 * each. A length that the file doesn't say is 0.
 */
record LastPacket(long at, long length) {

    static LastPacket read(InputStream list) throws IOException {
        var last = new LastPacket(0, 0);
        var in = new BufferedReader(new InputStreamReader(list, StandardCharsets.US_ASCII));
        for (var line = in.readLine(); line != null; line = in.readLine()) {
            var parts = line.split(",");
            if (parts.length > 0 && number(parts[0])) {
                long at = PictureTimes.micros(parts[0]);
                if (at >= last.at) {
                    last = new LastPacket(at, parts.length > 1 && number(parts[1]) ? Math.max(0, PictureTimes.micros(parts[1])) : 0);
                }
            }
        }
        return last;
    }

    private static boolean number(String text) {
        return !text.isEmpty() && Character.isDigit(text.charAt(text.length() - 1));         // else N/A
    }

    long end() {
        return at + length;
    }
}
