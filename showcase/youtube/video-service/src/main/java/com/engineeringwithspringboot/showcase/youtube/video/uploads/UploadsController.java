package com.engineeringwithspringboot.showcase.youtube.video.uploads;

import com.engineeringwithspringboot.showcase.youtube.video.VideoProperties;
import com.engineeringwithspringboot.showcase.youtube.video.clips.ClipView;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clips;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Status;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Views;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.ClipId;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import com.engineeringwithspringboot.showcase.youtube.video.web.Caller;
import com.engineeringwithspringboot.showcase.youtube.video.web.Problems;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.hibernate.validator.constraints.UniqueElements;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/uploads")
class UploadsController {

    private static final String FINGERPRINT = "^[0-9a-f]{64}$";
    private static final int WIDTH = 1920;                // processing-service refuses a larger picture
    private static final int HEIGHT = 1080;

    record NewUpload(
            @NotBlank @Size(min = 1, max = 100) String title,
            @NotNull @Size(max = 200) @Schema(description = "what you'll learn, in one line; may be empty") String summary,
            @NotNull @Min(1) Long sizeBytes,
            @NotNull @Pattern(regexp = FINGERPRINT, message = "must be 64 hex digits") String fingerprint) {
    }

    record Wanted(
            @NotNull @Pattern(regexp = FINGERPRINT, message = "must be 64 hex digits") String fingerprint,
            @NotNull @Size(min = 1, max = 20) @UniqueElements(message = "must name each part once")
            @Schema(description = "each at most the upload's number of parts")
            List<@NotNull @Min(1) Integer> parts) {
    }

    record Arrived(@NotNull @Size(max = 100) @Schema(description = "as storage answered it, with or without the quotes")
                   String etag) {
    }

    record Limits(long fileBytes, long clipSeconds, int unfinished,
                  @Schema(description = "in either orientation") int width, int height) {
    }

    record Open(Limits limits, @Schema(description = "unfinished ones, newest first") List<ClipView> items) {
    }

    @Schema(name = "Upload")
    record UploadView(UUID clipId, String title, String summary, long sizeBytes, String fingerprint,
                      @Schema(description = "every part but the last") long partBytes, int parts,
                      @Schema(description = "part numbers storage has in full, ascending") List<Integer> stored,
                      @Schema(description = "the others") List<Integer> missing) {
    }

    record PartAddress(int part, @Schema(format = "uri", description = "PUT the part's bytes here, nothing else. A "
            + "permission: never logged or shown") String url) {
    }

    record PartAddresses(@Schema(description = "in the order asked for") List<PartAddress> items, Instant expiresAt) {
    }

    record Noted(int part, @Schema(description = "parts reported so far") int stored, int parts) {
    }

    record Finished(UUID clipId,
                    @Schema(type = "string", allowableValues = {"unfinished", "finishing", "uploaded", "processing", "ready",
                            "refused"}) Status status, List<Fact> facts) {
    }

    private final Uploads uploads;
    private final Clips clips;
    private final Views views;
    private final Limits limits;

    UploadsController(Uploads uploads, Clips clips, Views views, VideoProperties properties) {
        this.uploads = uploads;
        this.clips = clips;
        this.views = views;
        this.limits = new Limits(properties.upload().maxFileSize().toBytes(), properties.upload().maxClipLength().toSeconds(),
                UploadRows.MOST_UNFINISHED, WIDTH, HEIGHT);
    }

    @Operation(operationId = "uploads", summary = "The limits, and the caller's unfinished uploads")
    @Problems(403)
    @GetMapping
    Open uploads(@Caller(maker = true) Person maker) {
        return new Open(limits, views.own(clips.unfinished(maker.id())));
    }

    @Operation(operationId = "openUpload", summary = "Announce a file",
            description = "409 too-many-unfinished with three already. 503 storage-unavailable: nothing was created. "
                    + "With an Idempotency-Key the request can be repeated: the same key gets the upload opened the first time, as it "
                    + "is now. Another announcement under the same key is a 400; after a 503 the key is free again")
    @Problems({400, 403, 404, 409, 503})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    UploadView open(@Caller(maker = true) Person maker,
                    @Parameter(description = "one per press of the button, e.g. a random UUID")
                    @RequestHeader(name = "Idempotency-Key", required = false) @Pattern(regexp = "^[A-Za-z0-9_-]{8,64}$") String key,
                    @Valid @RequestBody NewUpload file) {
        return view(uploads.open(maker, file.title(), file.summary(), file.sizeBytes(), file.fingerprint(), key));
    }

    @Operation(operationId = "upload", summary = "What storage has of it",
            description = "Asks storage itself, so a part whose report got lost counts. 409 upload-finished once it was finished")
    @Problems({404, 409, 503})
    @GetMapping("/{id}")
    UploadView upload(@Caller(maker = true) Person maker, @PathVariable String id) {
        return view(uploads.state(maker, ClipId.of(id)));
    }

    @Operation(operationId = "discardUpload", summary = "Discard it",
            description = "204 also the second time. 409 upload-finished once it was finished")
    @Problems({404, 409})
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(@Caller(maker = true) Person maker, @PathVariable String id) {
        uploads.discard(maker, ClipId.of(id));
    }

    @Operation(operationId = "uploadAddresses", summary = "Where to send parts, one signed address each, valid 1 hour",
            description = "409 different-file when the fingerprint isn't the announced one. An address may be asked for again, "
                    + "also for a part that is stored: sending a part again replaces it")
    @Problems({400, 404, 409})
    @PostMapping("/{id}/addresses")
    PartAddresses addresses(@Caller(maker = true) Person maker, @PathVariable String id, @Valid @RequestBody Wanted wanted) {
        var expires = Instant.now().plus(Storage.ADDRESS_VALID).truncatedTo(ChronoUnit.SECONDS);      // signed after this
        return new PartAddresses(uploads.addresses(maker, ClipId.of(id), wanted.fingerprint(), wanted.parts()).stream()
                .map(address -> new PartAddress(address.part(), address.url())).toList(), expires);
    }

    @Operation(operationId = "reportPart", summary = "This part has arrived",
            description = "Checked against storage. 409 part-not-stored: storage hasn't got it, or with another ETag or size")
    @Problems({400, 404, 409, 503})
    @PutMapping("/{id}/parts/{part}")
    Noted reportPart(@Caller(maker = true) Person maker, @PathVariable String id, @PathVariable @Min(1) int part,
                     @Valid @RequestBody Arrived arrived) {
        var noted = uploads.report(maker, ClipId.of(id), part, arrived.etag());
        return new Noted(part, noted.reported(), noted.parts());
    }

    @Operation(operationId = "finishUpload", summary = "That was all of it",
            description = "202 the first time and every time after it. 409 parts-missing, with their numbers: nothing changed. "
                    + "The status is finishing if storage needs longer than 8 s")
    @Problems({404, 409, 503})
    @PostMapping("/{id}/finish")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Finished finish(@Caller(maker = true) Person maker, @PathVariable String id) {
        var clip = uploads.finish(maker, ClipId.of(id));
        var facts = new ArrayList<>(List.of(Views.straightToStorage(clip)));
        if (clip.status() == Status.FINISHING) {
            facts.add(new Fact("finishing", "storage is still putting the file together; we look again every 10 s"));
        }
        return new Finished(clip.id(), clip.status(), facts);
    }

    private static UploadView view(Uploads.State state) {
        var upload = state.upload();
        return new UploadView(upload.id(), upload.title(), upload.summary(), upload.sizeBytes(), upload.fingerprint(),
                Parts.BYTES, upload.parts(),
                IntStream.rangeClosed(1, upload.parts()).filter(part -> !state.missing().contains(part)).boxed().toList(),
                state.missing());
    }
}
