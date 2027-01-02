package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.support.Fact;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A draft as its owner sees it. */
@Schema(name = "Draft", requiredProperties = {"id", "kind", "status", "caption", "sizeBytes", "createdAt", "upload", "refusal", "postId", "version", "facts"})
record DraftView(@Schema(format = "uuid") String id, Kind kind,
                 @Schema(type = "string", allowableValues = {"uploading", "finishing", "uploaded", "processing", "posted", "refused"}) Status status,
                 String caption, long sizeBytes, Instant createdAt,
                 @Schema(nullable = true, description = "while uploading; as reported, storage isn't asked") Progress upload,
                 @Schema(nullable = true, description = "when refused") Refusal refusal,
                 @Schema(nullable = true, format = "uuid", description = "when posted") String postId,
                 @Schema(description = "one more with every change") int version, List<Fact> facts) {

    @Schema(name = "Progress")
    record Progress(int parts, int stored) {
    }

    @Schema(name = "Refusal")
    record Refusal(@Schema(allowableValues = {"not-a-photo", "heic", "not-a-video", "no-picture", "too-long", "picture-too-large", "too-demanding",
                           "damaged", "gave-up"}) String reason, @Schema(description = "ready to show") String text) {
    }

    static final Fact SAME_REQUEST = new Fact("same-request", "Same request again: this draft already existed");

    static DraftView of(Draft draft, Fact... more) {
        var facts = new ArrayList<>(List.of(more));
        if (draft.status() != Status.UPLOADING) {
            facts.add(new Fact("straight-to-storage", size(draft.sizeBytes()) + " went straight to storage, in "
                    + (draft.parts() == 1 ? "1 part" : draft.parts() + " parts")));
        }
        if (draft.status() == Status.POSTED) {
            facts.add(new Fact("one-transaction", "Draft closed and post written in one transaction"));
        }
        return new DraftView(draft.id(), draft.kind(), draft.status(), draft.caption(), draft.sizeBytes(), draft.createdAt(),
                draft.status() == Status.UPLOADING ? new Progress(draft.parts(), draft.partsReported()) : null,
                draft.status() == Status.REFUSED ? new Refusal(draft.reason(), draft.refusalText()) : null, draft.postId(), draft.version(), facts);
    }

    /** 38.1 MB, 412 KB. */
    private static String size(long bytes) {
        double megabytes = bytes / 1048576.0;
        return megabytes >= 1 ? String.format(Locale.ROOT, "%.1f MB", megabytes) : Math.max(1, Math.round(bytes / 1024.0)) + " KB";
    }
}
