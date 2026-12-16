package com.engineeringwithspringboot.youtube.video.web;

import com.engineeringwithspringboot.youtube.video.metadata.MetadataCache;
import com.engineeringwithspringboot.youtube.video.metadata.Video.Status;
import com.engineeringwithspringboot.youtube.video.metadata.Videos;
import com.engineeringwithspringboot.youtube.video.web.ApiErrors.BadRequest;
import com.engineeringwithspringboot.youtube.video.web.ApiErrors.Conflict;
import com.engineeringwithspringboot.youtube.video.progress.ProgressTable;
import com.engineeringwithspringboot.youtube.video.progress.WriteBehindStore;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Called by processing-service (never routed by the gateway; {@link InternalAuth} checks its token): a video's
 * processing started or failed, or its media is published. Both calls are idempotent, so processing can retry them.
 */
@RestController
@RequestMapping("/internal")
class InternalController {

    record StatusChange(String status) {
    }

    private final Videos videos;
    private final MetadataCache cache;
    private final ProgressTable progressTable;
    private final ObjectProvider<WriteBehindStore> writeBehind;

    InternalController(Videos videos, MetadataCache cache, ProgressTable progressTable,
                       ObjectProvider<WriteBehindStore> writeBehind) {
        this.videos = videos;
        this.cache = cache;
        this.progressTable = progressTable;
        this.writeBehind = writeBehind;
    }

    @PutMapping("/videos/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void status(@PathVariable UUID id, @RequestBody StatusChange body) {
        var status = Status.valueOf(body.status());
        if (status != Status.PROCESSING && status != Status.FAILED) {
            throw new Conflict("processing may set PROCESSING or FAILED, not " + status);
        }
        if (videos.setStatus(id, status)) {
            cache.changed(id);
        }
    }

    /** A path under media/{id}/: segments of letters, digits, '_', '-' and '.', none of them "." or "..". */
    private static final java.util.regex.Pattern MEDIA_PATH =
            java.util.regex.Pattern.compile("(?!.*(^|/)\\.{1,2}(/|$))[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*");

    @PutMapping("/videos/{id}/media")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void media(@PathVariable UUID id, @RequestBody JsonNode media) {
        // Viewers get URLs built from these paths: each must stay under the video's own media/{id}/.
        var paths = new java.util.ArrayList<String>();
        if (media.hasNonNull("master")) {
            paths.add(media.get("master").asString());
        }
        for (var variant : media.path("variants")) {
            paths.add(variant.path("path").asString(""));
        }
        if (paths.isEmpty() || !paths.stream().allMatch(path -> MEDIA_PATH.matcher(path).matches())) {
            throw new BadRequest("media paths must be relative paths under the video's media: " + paths);
        }
        if (videos.publish(id, media.toString())) {
            cache.changed(id);
        }
    }

    /**
     * Reads of a video's row from Postgres (episode 7); rows of watch_progress written, and write-behind flushes that
     * wrote any (episode 9).
     */
    @GetMapping("/stats")
    Map<String, Long> stats() {
        return Map.of("metadataReads", videos.reads(), "progressWrites", progressTable.writes(),
                "progressFlushes", writeBehind.getIfAvailable() == null ? 0 : writeBehind.getIfAvailable().flushes());
    }
}
