package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.media.Cut;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Quality;
import com.engineeringwithspringboot.showcase.youtube.processing.media.Reason;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.temporal.activity.ActivityInterface;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The steps that only talk to video-service and storage. They never wait for a transcoding slot. */
@ActivityInterface
public interface ClipTasks {

    /** video-service's answer: yes, with whose clip it is and how many runs it has had with this one, or no with a reason. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Start(boolean start, String owner, Instant uploadedAt, String reason, long sizeBytes, int runs) {
    }

    /** {@code pieceBytes}: each piece's, in order. */
    record Rendition(Quality quality, List<Long> pieceBytes) {
    }

    /** {@code bandwidth}: each quality's, as the playlist has it; {@code bytes}: the playlists' own. */
    record Listed(List<Long> bandwidth, long bytes) {
    }

    /** contracts/schemas/published.schema.json */
    record Published(String playlist, String still, double lengthSeconds, boolean sound, long bytes,
                     List<PublishedQuality> qualities, Processing processing) {
    }

    record PublishedQuality(String name, int width, int height, long bitsPerSecond) {
    }

    /** May this run process the clip? Yes also makes it {@code processing}, and counts the run. */
    Start ask(String clipId);

    /** Writes the playlists, the one that names all others last. {@code sound}: null without. */
    Listed playlists(String clipId, Cut cut, List<Rendition> renditions, Bits sound);

    /** How often transcoding has been started on each piece that isn't finished, by the name of its task. */
    Map<String, Integer> tries();

    void reportPublished(String clipId, Published clip);

    void reportRefused(String clipId, Reason reason, Processing processing);

    /** The files in between, once nobody needs them. */
    void removeWork(String clipId);

    /** Those, and everything published. */
    void removeAll(String clipId);
}
