package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** When each picture of a file is shown, and which are keyframes; in microseconds, in order. From ffprobe's list, a line each. */
record PictureTimes(long[] times, long[] keyframes) {

    private static final long MICROS = 1_000_000;
    private static final int MOST = 1_500_000;          // 60 minutes at 240 a second are 864,000

    static PictureTimes read(InputStream list) throws IOException {
        var times = new long[4096];
        var keys = new long[64];
        int count = 0;
        int keyCount = 0;
        var in = new BufferedInputStream(list, 65_536);
        var line = new StringBuilder();
        for (int c; (c = in.read()) >= 0; ) {
            if (c != '\n') {
                if (line.length() < 100) {
                    line.append((char) c);
                }
                continue;
            }
            int comma = line.indexOf(",");
            if (comma > 0 && Character.isDigit(line.charAt(comma - 1))) {           // else N/A: a picture without a time
                if (count == MOST) {
                    throw new Tools.Failed(true, "more than " + MOST + " pictures");
                }
                long time = micros(line.substring(0, comma));
                times = with(times, count++, time);
                if (line.length() > comma + 1 && line.charAt(comma + 1) == 'K') {
                    keys = with(keys, keyCount++, time);
                }
            }
            line.setLength(0);
        }
        times = Arrays.copyOf(times, count);
        keys = Arrays.copyOf(keys, keyCount);
        Arrays.sort(times);
        Arrays.sort(keys);
        return new PictureTimes(times, keys);
    }

    private static long[] with(long[] all, int index, long value) {
        var target = index < all.length ? all : Arrays.copyOf(all, all.length * 2);
        target[index] = value;
        return target;
    }

    static long micros(String seconds) {
        return Math.round(Double.parseDouble(seconds) * 1_000_000);
    }

    /**
     * When the video ends: with its last picture, or later, if that one is shown for longer or the sound goes on. Less than a
     * tenth of a second more is nothing: the sound's last packet is always a little too long.
     *
     * @param frameTime how long a picture is shown, usually
     * @param later     when the last picture's own time is over, or the sound, in microseconds; whichever is later
     */
    Ratio end(Ratio frameTime, long later) {
        var end = Ratio.of(times[times.length - 1], MICROS).plus(frameTime);
        var other = Ratio.of(later, MICROS);
        return other.compareTo(end.plus(Ratio.of(1, 10))) > 0 ? other : end;
    }

    Ratio start() {
        return Ratio.of(times[0], MICROS);
    }

    /** The longest time without a keyframe, in microseconds. */
    long longestWithoutKeyframe() {
        if (keyframes.length == 0) {
            return times[times.length - 1] - times[0];
        }
        long longest = 0;
        for (int i = 0; i < keyframes.length; i++) {
            longest = Math.max(longest, (i + 1 < keyframes.length ? keyframes[i + 1] : times[times.length - 1]) - keyframes[i]);
        }
        return longest;
    }
}
