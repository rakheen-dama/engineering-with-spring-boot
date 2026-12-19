package com.engineeringwithspringboot.showcase.youtube.video.internal;

import com.engineeringwithspringboot.showcase.youtube.video.clips.Changes;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clip;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clips;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Processing;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Published;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Quality;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Refusal;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Status;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For processing-service only (contracts/openapi/internal-api.yaml). Every call may be made again, for a day. */
@RestController
@RequestMapping("/internal/clips")
class InternalController {

    private static final String PLAIN_PATH = "^[A-Za-z0-9_-]+([./][A-Za-z0-9_-]+)*$";

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Report(
            @NotNull @Size(max = 200) @Pattern(regexp = PLAIN_PATH) String playlist,
            @NotNull @Size(max = 200) @Pattern(regexp = PLAIN_PATH) String still,
            @NotNull @Positive Double lengthSeconds, @NotNull Boolean sound, @NotNull @Min(1) Long bytes,
            @NotNull @Size(min = 1, max = 3) List<@NotNull @Valid Quality> qualities,
            @NotNull @Valid Processing processing) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Refusing(
            @NotNull @Pattern(regexp = "not-a-video|no-picture|too-long|picture-too-large|too-demanding|damaged|gave-up")
            String reason,
            @NotNull @Size(max = 200) String text,
            @NotNull @Valid Processing processing) {
    }

    /** {@code run}: Temporal's id of it. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Run(@NotNull @Size(min = 1, max = 100) String run) {
    }

    sealed interface MayStart {
        boolean start();
    }

    /** {@code runs}: how many have been told yes, this one included. */
    record Yes(boolean start, String owner, long sizeBytes, Instant uploadedAt, int runs) implements MayStart {
    }

    record No(boolean start, String reason) implements MayStart {
    }

    /** {@code next}: ask for the next page with it; null on the last. */
    record WaitingClips(List<Clips.Waiting> items, String next) {
    }

    private final Changes changes;
    private final Clips clips;

    InternalController(Changes changes, Clips clips) {
        this.changes = changes;
        this.clips = clips;
    }

    @PostMapping("/{id}/start")
    MayStart start(@PathVariable String id, @Valid @RequestBody Run run) {
        return ClipId.read(id).map(clip -> start(clip, run.run())).orElseGet(() -> no("unknown-clip"));
    }

    private MayStart start(UUID id, String run) {
        var started = changes.start(id, run);
        if (started.isPresent()) {
            var clip = started.get().clip();
            return new Yes(true, clip.maker(), clip.sizeBytes(), clip.uploadedAt(), started.get().runs());
        }
        var clip = changes.unchanged(id);
        if (clip.isEmpty()) {
            return no("unknown-clip");
        }
        return switch (clip.get().status()) {
            case READY -> no("already-published");
            case REFUSED -> no("already-refused");
            case OPENING, UNFINISHED -> no("not-uploaded");
            case DISCARDED -> no("unknown-clip");
            case FINISHING, UPLOADED, PROCESSING -> start(id, run);         // since we tried, a moment ago
        };
    }

    private static MayStart no(String reason) {
        return new No(false, reason);
    }

    @PutMapping("/{id}/published")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void published(@PathVariable String id, @Valid @RequestBody Report report) {
        var clip = ClipId.of(id);
        var published = new Published(report.playlist(), report.still(), report.sound(), report.bytes(), report.qualities());
        if (changes.publish(clip, published, report.lengthSeconds(), report.processing()).isEmpty()
                && status(clip) != Status.READY) {
            throw notProcessing();
        }
    }

    @PutMapping("/{id}/refused")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void refused(@PathVariable String id, @Valid @RequestBody Refusing refusing) {
        var clip = ClipId.of(id);
        if (changes.refuse(clip, new Refusal(refusing.reason(), refusing.text()), refusing.processing()).isPresent()) {
            return;
        }
        switch (status(clip)) {
            case REFUSED -> { }
            case READY -> throw new Refused(Code.CLIP_READY, "this clip is published");
            default -> throw notProcessing();
        }
    }

    @GetMapping("/waiting")
    WaitingClips waiting(@RequestParam(required = false) @Size(max = 200) String after) {
        var page = clips.waiting(after);
        return new WaitingClips(page.items(), page.nextCursor());
    }

    private Status status(UUID id) {
        return changes.unchanged(id).map(Clip::status).orElseThrow(ClipId::notFound);
    }

    private static Refused notProcessing() {
        return new Refused(Code.CLIP_NOT_PROCESSING, "this clip isn't being processed");
    }
}
