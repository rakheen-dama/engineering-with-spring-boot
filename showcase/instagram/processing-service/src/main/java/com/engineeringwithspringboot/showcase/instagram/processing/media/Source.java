package com.engineeringwithspringboot.showcase.instagram.processing.media;

import java.util.List;

/**
 * What the check found in an uploaded video.
 *
 * @param format    what kind of file it is
 * @param width     of its picture, upright; {@code height} too
 * @param picture   the number of its video stream
 * @param sound     the number of its audio stream; null without sound
 * @param frameTime how long one of its pictures is shown, in seconds
 * @param rate      pictures a second in what is published
 * @param declared  how long the file says it is, in seconds; null when it doesn't. Only a hint: nothing is cut by it
 * @param rotation  how the pictures have to be turned: 0, 90, 180 or 270
 */
public record Source(Format format, int width, int height, int picture, Integer sound, Ratio frameTime, Ratio rate, Double declared, int rotation,
                     List<Quality> qualities) {
}
