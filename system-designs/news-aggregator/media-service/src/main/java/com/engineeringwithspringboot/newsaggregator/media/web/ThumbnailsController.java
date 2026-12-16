package com.engineeringwithspringboot.newsaggregator.media.web;

import com.engineeringwithspringboot.newsaggregator.media.Thumbnails;
import com.engineeringwithspringboot.newsaggregator.media.images.ImageUnavailable;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /thumbnails}: make thumbnails now and answer with their URLs (only episode 7's inline ❌ option calls
 * it). {@code GET /thumbnails/{article}/{size}}: a thumbnail stored in the database (episode 7b's db-blob ❌).
 */
@RestController
class ThumbnailsController {

    record Request(UUID articleId, String imageUrl) {
    }

    private final Thumbnails thumbnails;
    private final JdbcClient jdbc;

    ThumbnailsController(Thumbnails thumbnails, JdbcClient jdbc) {
        this.thumbnails = thumbnails;
        this.jdbc = jdbc;
    }

    @PostMapping("/thumbnails")
    Map<String, String> make(@RequestBody Request request) {
        return thumbnails.make(request.articleId(), 1, request.imageUrl(), false);
    }

    @ExceptionHandler(ImageUnavailable.class)
    ProblemDetail unavailable(ImageUnavailable e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    @GetMapping("/thumbnails/{articleId}/{size}")
    ResponseEntity<byte[]> blob(@PathVariable UUID articleId, @PathVariable String size) {
        return jdbc.sql("SELECT bytes FROM thumbnail_blobs WHERE article_id = :id AND size = :size")
                .param("id", articleId).param("size", size).query(byte[].class).optional()
                .map(bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePublic()).body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
