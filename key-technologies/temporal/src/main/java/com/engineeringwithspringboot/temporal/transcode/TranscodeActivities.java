package com.engineeringwithspringboot.temporal.transcode;

import io.temporal.activity.ActivityInterface;
import java.util.List;

/** Served on the {@code transcode} task queue by its own worker pool (in production, GPU machines). */
@ActivityInterface
public interface TranscodeActivities {

    String transcodeSegment(String videoId, int segment);

    void publish(String videoId, List<String> renditions);
}
