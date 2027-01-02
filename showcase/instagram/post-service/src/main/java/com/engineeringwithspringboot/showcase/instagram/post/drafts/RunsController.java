package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.posts.Media;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** For processing-service only (contracts/openapi/internal-api.yaml). */
@RestController
@RequestMapping("/internal/drafts")
class RunsController {

    /** {@code run}: Temporal's id of it. */
    record Run(@NotNull @Size(min = 1, max = 100) String run) {
    }

    record Ready(@NotNull @Valid Media media) {
    }

    record Refusing(@NotNull @Pattern(regexp = "not-a-photo|heic|not-a-video|no-picture|too-long|picture-too-large|too-demanding|damaged|gave-up",
                            message = "must be one of the contract's reasons") String reason,
                    @NotNull @Size(min = 1, max = 200) String text) {
    }

    sealed interface Start {
    }

    record Yes(boolean start, String ownerId, Kind kind, long sizeBytes, Instant uploadedAt, int runs) implements Start {
    }

    record No(boolean start, String reason) implements Start {
    }

    record WaitingDraft(String draftId, Instant uploadedAt) {
    }

    record WaitingDrafts(List<WaitingDraft> items, String next) {
    }

    private final Runs runs;
    private final DraftToPost posting;

    RunsController(Runs runs, DraftToPost posting) {
        this.runs = runs;
        this.posting = posting;
    }

    @PostMapping("/{draftId}/start")
    Start start(@PathVariable String draftId, @Valid @RequestBody Run run) {
        if (!Ids.isOne(draftId)) {
            return new No(false, "unknown-draft");
        }
        var may = runs.start(draftId, run.run());
        var draft = may.draft();
        return draft == null ? new No(false, may.why())
                : new Yes(true, draft.owner(), draft.kind(), draft.sizeBytes(), draft.uploadedAt(), draft.runs());
    }

    @PutMapping("/{draftId}/ready")
    DraftToPost.Posted ready(@PathVariable String draftId, @Valid @RequestBody Ready ready) {
        return posting.ready(Ids.there(draftId), ready.media());
    }

    @PutMapping("/{draftId}/refused")
    void refused(@PathVariable String draftId, @Valid @RequestBody Refusing refusing) {
        runs.refuse(Ids.there(draftId), refusing.reason(), refusing.text());
    }

    @GetMapping("/waiting")
    WaitingDrafts waiting(@RequestParam(required = false) @Size(max = 400) String after) {
        var page = runs.waiting(after);
        return new WaitingDrafts(page.items().stream().map(draft -> new WaitingDraft(draft.id(), draft.uploadedAt())).toList(), page.next());
    }
}
