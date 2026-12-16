package com.engineeringwithspringboot.youtube.processing.workflow;

import com.engineeringwithspringboot.youtube.processing.ProcessingProperties.Rung;
import java.util.List;

/** What the workflow and its activities pass each other (serialized into Temporal's history). */
public final class Model {

    private Model() {
    }

    /**
     * One video's processing, with the options it runs under (taken from the configuration when it starts, so a run
     * keeps them whatever the configuration says later: the workflow code must be deterministic).
     * {@code heartbeatMillis}: how soon an activity whose worker died is retried elsewhere. {@code maxPendingTranscodes}:
     * transcodes scheduled and not yet finished, at most (Temporal refuses more than 2,000 pending activities per run).
     */
    public record VideoJob(String videoId, String sourceKey, String output, String pipeline, String handoff,
                           List<Rung> ladder, double segmentSeconds, long heartbeatMillis, int maxPendingTranscodes) {
    }

    /** A chunk of the source in object storage (work/). */
    public record ChunkRef(int index, String key, double startSeconds, double durationSeconds) {
    }

    /**
     * A transcoded segment: where it is ({@code key}), or with the {@code bytes} handoff (episode 4b), the segment
     * itself.
     */
    public record Segment(int chunk, String rung, String key, long sizeBytes, double durationSeconds, byte[] bytes) {
    }

    /** What video-service publishes: contracts/openapi/video-service.yaml, {@code Media}. */
    public record MediaDoc(String kind, double durationSeconds, String master, List<VariantDoc> variants) {
    }

    /**
     * One playable stream; {@code bandwidth} is its peak bit rate (bits/s). A player picks one stream from this list
     * at the start; only the {@code abr} output's multivariant playlist ({@code master}) lets an HLS player switch
     * between them as it plays.
     */
    public record VariantDoc(String name, int width, int height, long bandwidth, String codecs, String container,
                             String path) {
    }
}
