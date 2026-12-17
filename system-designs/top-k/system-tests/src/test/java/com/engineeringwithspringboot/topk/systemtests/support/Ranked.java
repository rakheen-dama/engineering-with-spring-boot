package com.engineeringwithspringboot.topk.systemtests.support;

import java.util.Comparator;

/** A video and its views, as the API returns them; ordered as the API orders them (views, then video id). */
public record Ranked(String videoId, long views) {

    public static final Comparator<Ranked> ORDER =
            Comparator.comparingLong(Ranked::views).reversed().thenComparing(Ranked::videoId);

    @Override
    public String toString() {
        return videoId + "=" + views;
    }
}
