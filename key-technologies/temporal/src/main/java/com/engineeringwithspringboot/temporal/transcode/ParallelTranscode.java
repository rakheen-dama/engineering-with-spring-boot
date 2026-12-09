package com.engineeringwithspringboot.temporal.transcode;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Fan out, then fan in: start every segment, then wait for all of them. One workflow task
 * schedules every segment, and the fleet transcodes them side by side. The list of promises
 * keeps the segments in order however they finish.
 */
public class ParallelTranscode implements TranscodeWorkflow {

    private final TranscodeActivities activities = Workflow.newActivityStub(TranscodeActivities.class,
            ActivityOptions.newBuilder().setTaskQueue(TranscodeFleet.QUEUE).setStartToCloseTimeout(Duration.ofMinutes(1)).build());

    @Override
    public List<String> transcode(String videoId, int segments) {
        var pending = new ArrayList<Promise<String>>();
        for (int segment = 0; segment < segments; segment++) {
            pending.add(Async.function(activities::transcodeSegment, videoId, segment));
        }
        Promise.allOf(pending).get();
        var renditions = pending.stream().map(Promise::get).toList();
        activities.publish(videoId, renditions);
        return renditions;
    }
}
