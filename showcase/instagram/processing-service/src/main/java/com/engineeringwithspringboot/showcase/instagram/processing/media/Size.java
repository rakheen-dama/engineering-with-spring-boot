package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.util.ArrayList;
import java.util.List;

/** In which sizes a picture is published (contracts/media.md, "Widths"). */
public record Size(int width, int height) {

    private static final List<Integer> SMALLER = List.of(320, 640);
    private static final int WIDEST = 1080;
    /** WebP ends at 16,383. Only a picture one pixel wide, which becomes two wide, would be higher than this. */
    private static final int HIGHEST = 16_000;

    /** The smallest first, never larger than the picture, always at least one. {@code width} and {@code height}: upright. */
    static List<Size> of(int width, int height) {
        int own = Math.min(WIDEST, Math.max(2, width - width % 2));
        var all = new ArrayList<Size>();
        for (int smaller : SMALLER) {
            if (smaller < own) {
                all.add(scaled(smaller, width, height));
            }
        }
        all.add(scaled(own, width, height));
        return all;
    }

    private static Size scaled(int to, int width, int height) {
        long pairs = ((long) to * height + width) / (2L * width);          // rounded to the nearest, a half up
        return new Size(to, Math.clamp(2 * pairs, 2, HIGHEST));
    }

    /** So that its longer side has at most so many pixels. */
    Size within(int longest) {
        double scale = Math.min(1, (double) longest / Math.max(width, height));
        return new Size(Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)));
    }

    Size turned() {
        return new Size(height, width);
    }

    @Override
    public String toString() {
        return width + ":" + height;
    }
}
