package com.engineeringwithspringboot.temporal.transcode;

import com.engineeringwithspringboot.temporal.WorkerSpec;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerOptions;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The transcoding workers: only activities, on their own task queue, sized for their own
 * hardware. Workflows on any queue send work here by naming the queue in their activity options.
 */
@Component
class TranscodeFleet implements WorkerSpec, TranscodeActivities {

    static final String QUEUE = "transcode";

    private final JdbcClient jdbc;

    TranscodeFleet(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String taskQueue() {
        return QUEUE;
    }

    @Override
    public WorkerOptions options() {
        return WorkerOptions.newBuilder().setMaxConcurrentActivityExecutionSize(8).build();
    }

    @Override
    public void register(Worker worker) {
        worker.registerActivitiesImplementations(this);
    }

    @Override
    public String transcodeSegment(String videoId, int segment) {
        return videoId + "/segment-" + segment + ".mp4";
    }

    @Override
    public void publish(String videoId, List<String> renditions) {
        jdbc.sql("INSERT INTO videos (video_id, segments) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(videoId, renditions.size()).update();
    }
}
