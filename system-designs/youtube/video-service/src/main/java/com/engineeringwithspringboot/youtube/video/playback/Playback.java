package com.engineeringwithspringboot.youtube.video.playback;

import com.engineeringwithspringboot.youtube.video.VideoProperties;
import com.engineeringwithspringboot.youtube.video.metadata.Video;
import com.engineeringwithspringboot.youtube.video.storage.Storage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Turns what processing published (paths under {@code media/<videoId>/}) into URLs a viewer streams from. Episode 8
 * chooses where ({@code video.playback.mode}):
 * <ul>
 *   <li>{@code origin} ❌: straight from object storage. Every viewer's every segment is a request to the origin,
 *       however popular the video, and from wherever the viewer is.</li>
 *   <li>{@code cdn}: through the edge, with a token in the path ({@code /v/<token>/<expires>/<bucket>/<id>/...}).
 *       The playlists' relative segment URIs inherit it, and the edge caches by object path, so every viewer of a
 *       video shares one cache entry per segment.</li>
 * </ul>
 */
@Component
public class Playback {

    private final VideoProperties.Playback settings;
    private final VideoProperties.Storage storageSettings;
    private final String bucket;
    private final JsonMapper json;
    private final Clock clock;

    public Playback(VideoProperties properties, Storage storage, JsonMapper json) {
        this.settings = properties.playback();
        this.storageSettings = properties.storage();
        this.bucket = storage.bucket();
        this.json = json;
        this.clock = Clock.systemUTC();
    }

    /** The published media with a {@code url} beside every path, or null if the video isn't ready. */
    public JsonNode of(Video video) {
        if (video.media() == null) {
            return null;
        }
        var media = (ObjectNode) json.readTree(video.media());
        var base = base(video);
        if (media.hasNonNull("master")) {
            media.put("masterUrl", base + media.get("master").asString());
        }
        for (var variant : media.withArray("variants")) {
            ((ObjectNode) variant).put("url", base + variant.get("path").asString());
        }
        media.put("via", settings.mode());
        return media;
    }

    private String base(Video video) {
        if (settings.mode().equals("origin")) {
            return storageSettings.publicEndpoint() + "/" + bucket + "/media/" + video.id() + "/";
        }
        long expires = clock.instant().plus(settings.tokenTtl()).getEpochSecond();
        return settings.edgeBaseUrl() + "/v/" + token(expires, video) + "/" + expires + "/" + bucket + "/"
                + video.id() + "/";
    }

    /** What the edge's secure_link_md5 computes: base64url(md5("<expires>/<bucket>/<id> <secret>")), unpadded. */
    private String token(long expires, Video video) {
        try {
            var md5 = MessageDigest.getInstance("MD5").digest(
                    (expires + "/" + bucket + "/" + video.id() + " " + settings.edgeSecret())
                            .getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(md5);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
