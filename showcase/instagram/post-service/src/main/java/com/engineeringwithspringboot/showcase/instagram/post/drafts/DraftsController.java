package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.DIFFERENT_FILE;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.DRAFT_FINISHED;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.INVALID_REQUEST;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.NOT_FOUND;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.PARTS_MISSING;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.PART_NOT_STORED;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.STORAGE_UNAVAILABLE;
import static com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code.TOO_MANY_DRAFTS;

import com.engineeringwithspringboot.showcase.instagram.post.PostProperties;
import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.InvalidInput;
import com.engineeringwithspringboot.showcase.instagram.post.web.Caller;
import com.engineeringwithspringboot.showcase.instagram.post.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.IntStream;
import org.hibernate.validator.constraints.UniqueElements;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
@RequestMapping("/api/drafts")
class DraftsController {

    private static final String FINGERPRINT = "[0-9a-f]{64}";
    private static final String KEY = "[A-Za-z0-9_-]{16,64}";
    private static final int CAPTION = 2_000;
    private static final int LIST = 50;
    private static final Duration POSTED_SHOWN = Duration.ofMinutes(10);

    record NewDraft(@NotNull @Schema(description = "what the sender takes it for. It decides which limits hold") Kind kind,
                    @NotNull @Schema(maxLength = CAPTION, description = "may be empty; blanks at its ends are cut off") String caption,
                    @NotNull @Min(1) Long sizeBytes,
                    @NotNull @Pattern(regexp = FINGERPRINT, message = "must be 64 hex digits") String fingerprint) {
    }

    record Wanted(@NotNull @Pattern(regexp = FINGERPRINT, message = "must be 64 hex digits") String fingerprint,
                  @NotNull @Size(min = 1, max = 20) @UniqueElements(message = "must name each part once")
                  @Schema(description = "each at most the upload's number of parts") List<@NotNull @Min(1) Integer> parts) {
    }

    record Arrived(@NotNull @Size(min = 1, max = 100) @Schema(description = "as storage answered it, with or without the quotes") String etag) {
    }

    record Limits(long photoBytes, long videoBytes, long videoSeconds, int captionCharacters, int uploads) {
    }

    record Drafts(Limits limits, @Schema(description = "newest first") List<DraftView> items) {
    }

    @Schema(name = "Upload")
    record UploadView(String draftId, long sizeBytes, String fingerprint, @Schema(description = "every part but the last") long partBytes, int parts,
                      @Schema(description = "part numbers storage has in full, ascending") List<Integer> stored,
                      @Schema(description = "the others") List<Integer> missing) {
    }

    record PartAddress(int part, @Schema(format = "uri", description = "PUT the part's bytes here, nothing else. A permission: never logged or shown")
                       String url) {

        @Override
        public String toString() {
            return "PartAddress[" + part + "]";
        }
    }

    record PartAddresses(@Schema(description = "in the order asked for") List<PartAddress> items, Instant expiresAt) {
    }

    record Noted(int part, @Schema(description = "parts reported so far") int stored, int parts) {
    }

    private final Uploads uploads;
    private final DraftTable drafts;
    private final InstantSource clock;
    private final Limits limits;

    DraftsController(Uploads uploads, DraftTable drafts, InstantSource clock, PostProperties properties) {
        this.uploads = uploads;
        this.drafts = drafts;
        this.clock = clock;
        var limits = properties.limits();
        this.limits = new Limits(limits.photo().toBytes(), limits.video().toBytes(), limits.videoLength().toSeconds(), CAPTION, Uploads.MOST_UNFINISHED);
    }

    @Operation(operationId = "drafts", summary = "The caller's drafts, and the limits",
            description = "The newest 50 and every unfinished upload, from an index that may be a moment behind: of two answers that differ, the higher version is right")
    @GetMapping
    Drafts drafts(@Caller String person) {
        var posted = clock.instant().minus(POSTED_SHOWN);
        var shown = drafts.newestOf(person).stream()
                .filter(draft -> draft.status().isShown() && (draft.status() != Status.POSTED || draft.closedAt().isAfter(posted))).toList();
        return new Drafts(limits, IntStream.range(0, shown.size()).filter(i -> i < LIST || shown.get(i).status() == Status.UPLOADING)
                .mapToObj(i -> DraftView.of(shown.get(i))).toList());
    }

    @Operation(operationId = "announce", summary = "Announce a file to post",
            description = "201 the first time; 200 when the same key comes again, with the draft as it is now. 400 naming Idempotency-Key: it was used "
                    + "for something else. 404: that draft was discarded. 503 storage-unavailable: the same key goes on with it")
    @ApiResponse(responseCode = "200", description = "it was there already")
    @ApiResponse(responseCode = "201", description = "new")
    @MayAnswer({INVALID_REQUEST, NOT_FOUND, TOO_MANY_DRAFTS, STORAGE_UNAVAILABLE})
    @PostMapping
    ResponseEntity<DraftView> announce(@Caller String person,
                                       @Parameter(description = "one for each press of Post, e.g. a random UUID") @RequestHeader("Idempotency-Key")
                                       @Pattern(regexp = KEY, message = "must be 16 to 64 letters, digits, - or _") String key,
                                       @Valid @RequestBody NewDraft draft) {
        var caption = draft.caption().strip();
        if (caption.codePointCount(0, caption.length()) > CAPTION) {
            throw new InvalidInput("caption", "at most " + CAPTION + " characters");
        }
        var announced = uploads.announce(person, key, new Uploads.File(draft.kind(), caption, draft.sizeBytes(), draft.fingerprint()));
        return announced.isNew() ? ResponseEntity.status(HttpStatus.CREATED).body(DraftView.of(announced.draft()))
                : ResponseEntity.ok(DraftView.of(announced.draft(), DraftView.SAME_REQUEST));
    }

    @Operation(operationId = "draft", summary = "One draft, as it is this moment")
    @MayAnswer(NOT_FOUND)
    @GetMapping("/{draftId}")
    DraftView draft(@Caller String person, @PathVariable String draftId) {
        return DraftView.of(uploads.find(person, Ids.there(draftId)));
    }

    @Operation(operationId = "discard", summary = "Discard it",
            description = "While it uploads, or after a refusal. 204 also the second time. Otherwise 409 draft-finished")
    @MayAnswer({NOT_FOUND, DRAFT_FINISHED})
    @DeleteMapping("/{draftId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void discard(@Caller String person, @PathVariable String draftId) {
        uploads.discard(person, Ids.there(draftId));
    }

    @Operation(operationId = "upload", summary = "What storage has of it",
            description = "Asks storage itself, so a part whose report got lost counts. 409 draft-finished once it was finished")
    @MayAnswer({NOT_FOUND, DRAFT_FINISHED, STORAGE_UNAVAILABLE})
    @GetMapping("/{draftId}/upload")
    UploadView upload(@Caller String person, @PathVariable String draftId) {
        var state = uploads.state(person, Ids.there(draftId));
        var draft = state.draft();
        return new UploadView(draft.id(), draft.sizeBytes(), draft.fingerprint(), Parts.BYTES, draft.parts(),
                IntStream.rangeClosed(1, draft.parts()).filter(part -> !state.missing().contains(part)).boxed().toList(), state.missing());
    }

    @Operation(operationId = "addresses", summary = "Where to send parts, one signed address each, valid 1 hour",
            description = "409 different-file when the fingerprint isn't the announced one. A part may be sent again: that replaces it")
    @MayAnswer({INVALID_REQUEST, NOT_FOUND, DIFFERENT_FILE, DRAFT_FINISHED})
    @PostMapping("/{draftId}/addresses")
    PartAddresses addresses(@Caller String person, @PathVariable String draftId, @Valid @RequestBody Wanted wanted) {
        var expires = Instant.now().plus(Storage.ADDRESS_VALID).truncatedTo(ChronoUnit.SECONDS);       // signed after this, and by the system's clock
        return new PartAddresses(uploads.addresses(person, Ids.there(draftId), wanted.fingerprint(), wanted.parts()).stream()
                .map(address -> new PartAddress(address.part(), address.url())).toList(), expires);
    }

    @Operation(operationId = "reportPart", summary = "This part has arrived",
            description = "Checked against storage. 409 part-not-stored: send it again")
    @MayAnswer({INVALID_REQUEST, NOT_FOUND, PART_NOT_STORED, DRAFT_FINISHED, STORAGE_UNAVAILABLE})
    @PutMapping("/{draftId}/parts/{part}")
    Noted reportPart(@Caller String person, @PathVariable String draftId, @PathVariable @Min(1) int part, @Valid @RequestBody Arrived arrived) {
        var draft = uploads.report(person, Ids.there(draftId), part, arrived.etag());
        return new Noted(part, draft.partsReported(), draft.parts());
    }

    @Operation(operationId = "finish", summary = "That was all of it",
            description = "202 the first time and every time after it, with the draft as it is now. 409 parts-missing, with their numbers: nothing "
                    + "changed. Its status is finishing if storage needs longer than 8 s")
    @MayAnswer({NOT_FOUND, PARTS_MISSING, STORAGE_UNAVAILABLE})
    @PostMapping("/{draftId}/finish")
    @ResponseStatus(HttpStatus.ACCEPTED)
    DraftView finish(@Caller String person, @PathVariable String draftId) {
        return DraftView.of(uploads.finish(person, Ids.there(draftId)));
    }
}
