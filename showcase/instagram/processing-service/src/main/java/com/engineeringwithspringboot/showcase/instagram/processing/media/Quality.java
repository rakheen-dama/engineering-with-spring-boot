package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.util.ArrayList;
import java.util.List;

/** One of the sizes a video is published in. {@code kilobits}: at most so many a second. */
public record Quality(String name, int width, int height, int kilobits) {

    private static final List<Quality> BOXES = List.of(new Quality("720p", 1280, 720, 2500),
            new Quality("480p", 854, 480, 1050), new Quality("240p", 426, 240, 350));

    /**
     * The largest first. Never larger than the source; for an upright source the boxes are turned; and a quality that the
     * next smaller box would hold as well is left out.
     */
    static List<Quality> of(double width, double height) {
        boolean upright = height > width;
        var all = new ArrayList<Quality>();
        for (int i = 0; i < BOXES.size(); i++) {
            var box = BOXES.get(i).turned(upright);
            if (i + 1 < BOXES.size()) {
                var next = BOXES.get(i + 1).turned(upright);
                if (width <= next.width && height <= next.height) {
                    continue;
                }
            }
            double scale = Math.min(1, Math.min(box.width / width, box.height / height));
            all.add(new Quality(box.name, even(width * scale), even(height * scale), box.kilobits));
        }
        return all;
    }

    private Quality turned(boolean upright) {
        return upright ? new Quality(name, height, width, kilobits) : this;
    }

    private static int even(double pixels) {
        return Math.max(2, 2 * (int) Math.rint(pixels / 2));
    }
}
