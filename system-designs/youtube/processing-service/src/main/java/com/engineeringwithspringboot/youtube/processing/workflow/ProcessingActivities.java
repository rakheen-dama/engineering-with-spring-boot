package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties.Rung;
import com.engineeringwithspringboot.youtube.processing.media.Transcoder.Probe;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.ChunkRef;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.MediaDoc;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.Segment;
import com.engineeringwithspringboot.youtube.processing.workflow.Model.VideoJob;
import io.temporal.activity.ActivityInterface;
import java.util.List;

/** The workflow's steps. Each runs on whichever worker takes it, and reads and writes object storage by key. */
@ActivityInterface
public interface ProcessingActivities {

    /** Tells video-service the video is being processed. */
    void markProcessing(String videoId);

    Probe probe(VideoJob job);

    /** The {@code original} output: the upload, published as it is. */
    MediaDoc publishOriginal(VideoJob job, Probe probe);

    /** The source, cut at keyframes into chunks under work/. */
    List<ChunkRef> split(VideoJob job);

    /** One chunk into one rung: a segment (in media/ or work/, or returned whole with the bytes handoff). */
    Segment transcode(VideoJob job, ChunkRef chunk, Rung rung);

    /** The playlists (or whole-file renditions) over the transcoded segments. */
    MediaDoc packageMedia(VideoJob job, Probe probe, List<Segment> segments);

    /** Episode 4's {@code single-job}: split, every transcode and packaging, in this one activity. */
    MediaDoc transcodeAll(VideoJob job, Probe probe);

    /** Tells video-service the video is ready, with what was published. */
    void publish(String videoId, MediaDoc media);

    void markFailed(String videoId, String reason);

    /** Deletes the pipeline's work files (work/): chunks, and the renditions output's segments. */
    void cleanUp(VideoJob job);
}
