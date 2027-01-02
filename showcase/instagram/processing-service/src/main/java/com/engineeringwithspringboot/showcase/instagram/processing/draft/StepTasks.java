package com.engineeringwithspringboot.showcase.instagram.processing.draft;

import com.engineeringwithspringboot.showcase.instagram.processing.media.Cut;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Playlists.Bits;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Quality;
import com.engineeringwithspringboot.showcase.instagram.processing.media.Reason;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.temporal.activity.ActivityInterface;
import java.time.Instant;
import java.util.List;

/** The steps that only talk to post-service and storage. They never wait for ffmpeg. */
@ActivityInterface
public interface StepTasks {

    /** post-service's answer: yes, with whose draft it is and how many runs it has had with this one, or no with a reason. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Start(boolean start, String ownerId, String kind, long sizeBytes, Instant uploadedAt, int runs, String reason) {
    }

    /**
     * What post-service made of a report.
     *
     * @param postId   there is a post
     * @param no       else: its code, when the draft was closed already or isn't there
     * @param unwanted nobody will ever ask for its files again: it is refused or discarded, or nobody knows it
     */
    record Told(String postId, String no, boolean unwanted) {
    }

    /** {@code pieceBytes}: each piece's, in order. */
    record Rendition(Quality quality, List<Long> pieceBytes) {
    }

    /** May this run process the draft? Yes also makes it {@code processing}, and counts the run. */
    Start ask(String draftId);

    /** Writes the playlists, the one that names all others last. {@code sound}: null without. @return each quality's bandwidth */
    List<Long> playlists(String draftId, Cut cut, List<Rendition> renditions, Bits sound);

    Told ready(String draftId, Media media);

    /** @param photo else a video: some reasons are put differently */
    Told refused(String draftId, boolean photo, Reason reason);

    /** The files in between, once nobody needs them. */
    void removeWork(String draftId);

    /** Those, and everything published. */
    void removeMade(String draftId);

    /** What was uploaded. Only of a draft that won't become a post: else it is kept. */
    void removeUpload(String draftId);
}
