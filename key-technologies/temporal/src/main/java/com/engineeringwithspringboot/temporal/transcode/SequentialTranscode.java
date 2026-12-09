package com.engineeringwithspringboot.temporal.transcode;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * ❌ Waits for each segment before asking for the next. Each segment costs a full round trip
 * through the cluster (a workflow task per segment), and the transcoding fleet works on one
 * segment at a time however many machines it has.
 */
public class SequentialTranscode implements TranscodeWorkflow {

    private final TranscodeActivities activities = Workflow.newActivityStub(TranscodeActivities.class,
            ActivityOptions.newBuilder().setTaskQueue(TranscodeFleet.QUEUE).setStartToCloseTimeout(Duration.ofMinutes(1)).build());

    @Override
    public List<String> transcode(String videoId, int segments) {
        var renditions = new ArrayList<String>();
        for (int segment = 0; segment < segments; segment++) {
            renditions.add(activities.transcodeSegment(videoId, segment));
        }
        activities.publish(videoId, renditions);
        return renditions;
    }
}
