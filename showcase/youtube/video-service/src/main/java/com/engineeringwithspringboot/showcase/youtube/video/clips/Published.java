package com.engineeringwithspringboot.showcase.youtube.video.clips;

import java.util.List;

/** The files of a ready clip, by their paths below {@code media/<clip id>/}, and its qualities, the largest first. */
public record Published(String playlist, String still, boolean sound, long bytes, List<Quality> qualities) {
}
