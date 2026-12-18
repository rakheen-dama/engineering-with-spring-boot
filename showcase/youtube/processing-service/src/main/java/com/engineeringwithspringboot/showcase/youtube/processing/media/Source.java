package com.engineeringwithspringboot.showcase.youtube.processing.media;

import java.util.List;

/**
 * What the check found in an uploaded file.
 *
 * @param picture   the number of its video stream
 * @param sound     the number of its audio stream; null without sound
 * @param frameTime how long one of its pictures is shown, in seconds
 * @param rate      pictures a second in the published clip
 * @param rotation  how the pictures have to be turned: 0, 90, 180 or 270
 */
public record Source(int picture, Integer sound, Ratio frameTime, Ratio rate, int rotation, List<Quality> qualities) {
}
