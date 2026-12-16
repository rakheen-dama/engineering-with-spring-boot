package com.engineeringwithspringboot.youtube.video.web;

import com.engineeringwithspringboot.youtube.video.metadata.MetadataCache;
import com.engineeringwithspringboot.youtube.video.metadata.Videos;
import com.engineeringwithspringboot.youtube.video.playback.Playback;
import com.engineeringwithspringboot.youtube.video.upload.Uploads;
import com.engineeringwithspringboot.youtube.video.web.ApiErrors.NotFound;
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
import tools.jackson.databind.JsonNode;

/** The public API (through the gateway): upload a video, then watch it. contracts/openapi/video-service.yaml. */
@RestController
@RequestMapping("/videos")
class VideoController {

    record NewVideo(String title, long sizeBytes, String contentType) {
    }

    record PartReport(String etag) {
    }

    /** What a viewer gets: the status, and once READY, where to stream from. */
    record VideoView(UUID id, String title, String status, JsonNode playback) {
    }

    private final Uploads uploads;
    private final Videos videos;
    private final MetadataCache cache;
    private final Playback playback;

    VideoController(Uploads uploads, Videos videos, MetadataCache cache, Playback playback) {
        this.uploads = uploads;
        this.videos = videos;
        this.cache = cache;
        this.playback = playback;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Uploads.Created create(@RequestBody NewVideo body) {
        return uploads.create(body.title(), body.sizeBytes(), body.contentType());
    }

    @GetMapping("/{id}")
    VideoView get(@PathVariable UUID id) {
        var video = cache.get(id, videos::find).orElseThrow(() -> new NotFound("no video " + id));
        return new VideoView(video.id(), video.title(), video.status().name(), playback.of(video));
    }

    @GetMapping("/{id}/upload")
    Uploads.Instructions upload(@PathVariable UUID id, @RequestParam(required = false) String contentType) {
        return uploads.resume(id, contentType);
    }

    @PutMapping("/{id}/upload/parts/{partNumber}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reportPart(@PathVariable UUID id, @PathVariable int partNumber, @RequestBody PartReport body) {
        uploads.reportPart(id, partNumber, body.etag());
    }

    @PostMapping("/{id}/upload/complete")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void complete(@PathVariable UUID id) {
        uploads.complete(id);
    }
}
