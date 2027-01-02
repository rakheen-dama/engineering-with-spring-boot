package com.engineeringwithspringboot.showcase.instagram.post.posts;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** A post as everybody gets it, the caches too. Its media are ready, always, and its addresses are the edge's and good for ever. */
@Schema(name = "Post", requiredProperties = {"id", "authorId", "caption", "kind", "createdAt", "width", "height", "preview", "pictures", "video"})
record PostView(String id, String authorId, String caption, Kind kind, Instant createdAt,
                @Schema(description = "of the largest picture or quality") int width, int height,
                @Schema(description = "tiny, a data URI: show it blurred until the file is there") String preview,
                @Schema(description = "the smallest first: the photo, or a still of the video") List<Picture> pictures,
                @Schema(nullable = true, description = "null for a photo") Video video) {

    @Schema(name = "Picture")
    record Picture(int width, int height, @Schema(format = "uri") String webpUrl, @Schema(format = "uri") String jpegUrl) {
    }

    @Schema(name = "Video")
    record Video(@Schema(format = "uri", description = "HLS, all qualities") String playlistUrl, double seconds,
                 @Schema(description = "false: the source had none") boolean sound,
                 @Schema(description = "the largest first") List<Media.Quality> qualities) {
    }

    /** {@code folder}: where the edge has this post's files. */
    static PostView of(Post post, String folder) {
        var media = post.media();
        var video = media.video();
        return new PostView(post.id(), post.authorId(), post.caption(), post.kind(), post.createdAt(), media.width(), media.height(), media.preview(),
                media.pictures().stream().map(p -> new Picture(p.width(), p.height(), folder + p.webp(), folder + p.jpeg())).toList(),
                video == null ? null : new Video(folder + video.playlist(), video.seconds(), video.sound(), video.qualities()));
    }
}
