package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.Attempt.Notes;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Ratio;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.Bucket;
import com.engineeringwithspringboot.showcase.youtube.processing.storage.Keys;
import io.temporal.activity.Activity;
import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.workflowservice.v1.DescribeWorkflowExecutionRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
public class ClipWork implements ClipTasks {

    private final VideoService videoService;
    private final Bucket bucket;

    ClipWork(VideoService videoService, Bucket bucket) {
        this.videoService = videoService;
        this.bucket = bucket;
    }

    @Override
    public Start ask(String clipId) {
        return Attempt.of("ask", attempt -> videoService.mayIStart(clipId, attempt.run()));
    }

    @Override
    public Listed playlists(String clipId, Cut cut, List<Rendition> renditions, Bits sound) {
        return Attempt.of("playlists", attempt -> {
            var seconds = cut.pieces().stream().map(p -> Ratio.of(p.frames()).by(cut.rate()).toDouble()).toList();
            var bits = new ArrayList<Bits>();
            long bytes = 0;
            for (var rendition : renditions) {
                bits.add(Bits.of(rendition.pieceBytes(), seconds, cut.length().toDouble()).plus(sound == null ? Bits.NONE : sound));
                bytes += write(Playlists.quality(cut), Keys.media(clipId, rendition.quality().name() + "/index.m3u8"));
                attempt.answered();
            }
            if (sound != null) {
                write(new String(bucket.read(Keys.work(clipId, MediaWork.SOUND_PLAYLIST)), StandardCharsets.UTF_8),
                        Keys.media(clipId, "sound/index.m3u8"));
            }
            var qualities = renditions.stream().map(Rendition::quality).toList();
            bytes += write(Playlists.master(qualities, bits, cut.rate(), sound != null), Keys.media(clipId, "master.m3u8"));
            return new Listed(bits.stream().map(Bits::bandwidth).toList(), bytes);
        });
    }

    private long write(String playlist, String key) {
        bucket.write(playlist, key);
        return playlist.length();
    }

    @Override
    public Map<String, Integer> tries() {
        return Attempt.of("tries", attempt -> startedOfThisRun());
    }

    /** Asks Temporal about the run this task belongs to. */
    static Map<String, Integer> startedOfThisRun() {
        var context = Activity.getExecutionContext();
        var run = WorkflowExecution.newBuilder().setWorkflowId(context.getInfo().getWorkflowId())
                .setRunId(context.getInfo().getWorkflowRunId());
        return context.getWorkflowClient().getWorkflowServiceStubs().blockingStub()
                .describeWorkflowExecution(DescribeWorkflowExecutionRequest.newBuilder()
                        .setNamespace(context.getInfo().getNamespace()).setExecution(run).build())
                .getPendingActivitiesList().stream().map(Notes::of).filter(n -> n.begun() > 0)
                .collect(Collectors.toMap(Notes::task, Notes::begun));
    }

    @Override
    public void reportPublished(String clipId, Published clip) {
        Attempt.of("reportPublished", attempt -> videoService.published(clipId, clip));
    }

    @Override
    public void reportRefused(String clipId, Reason reason, Processing processing) {
        Attempt.of("reportRefused", attempt -> videoService.refused(clipId, reason, processing));
    }

    @Override
    public void removeWork(String clipId) {
        Attempt.of("removeWork", attempt -> {
            bucket.deleteAll(Keys.work(clipId, ""));
            return null;
        });
    }

    @Override
    public void removeAll(String clipId) {
        Attempt.of("removeAll", attempt -> {
            bucket.deleteAll(Keys.media(clipId, ""));
            bucket.deleteAll(Keys.work(clipId, ""));
            return null;
        });
    }
}
