package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.workflow.Model.MediaDoc;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.Segment;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VideoJob;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Async;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.ArrayList;

/**
 * The processing DAG (episode 4's {@code dag}): probe, split, then every (chunk, rung) transcode at once, spread over
 * every worker's free slots, then package and publish. Temporal records each finished step, so a worker that dies
 * costs only the transcodes it had in flight: they are retried on another worker once their heartbeat stops.
 * {@code single-job} ❌ runs all of it inside one activity: one worker, one core's worth of ffmpeg at a time, and a
 * crash starts it over. {@code original} ❌ (episode 2) skips transcoding altogether.
 */
public class ProcessVideoWorkflowImpl implements ProcessVideoWorkflow {

    @Override
    public MediaDoc process(VideoJob job) {
        var steps = Workflow.newActivityStub(ProcessingActivities.class, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofMinutes(30))
                .setHeartbeatTimeout(Duration.ofMillis(job.heartbeatMillis()))
                .setRetryOptions(RetryOptions.newBuilder()
                        .setInitialInterval(Duration.ofSeconds(1))
                        .setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(10))
                        .setMaximumAttempts(10)
                        .build())
                .build());
        try {
            steps.markProcessing(job.videoId());
            var probe = steps.probe(job);
            MediaDoc media;
            if (job.output().equals("original")) {
                media = steps.publishOriginal(job, probe);
            } else if (job.pipeline().equals("single-job")) {
                media = steps.transcodeAll(job, probe);
            } else {
                var chunks = steps.split(job);
                var transcodes = new ArrayList<Promise<Segment>>();
                for (var chunk : chunks) {
                    for (var rung : job.ladder()) {
                        transcodes.add(Async.function(steps::transcode, job, chunk, rung));
                    }
                }
                Promise.allOf(transcodes).get();
                media = steps.packageMedia(job, probe, transcodes.stream().map(Promise::get).toList());
            }
            steps.publish(job.videoId(), media);
            steps.cleanUp(job);
            return media;
        } catch (ActivityFailure e) {
            steps.markFailed(job.videoId(), String.valueOf(e.getCause() == null ? e : e.getCause().getMessage()));
            steps.cleanUp(job);
            throw e;
        }
    }
}
