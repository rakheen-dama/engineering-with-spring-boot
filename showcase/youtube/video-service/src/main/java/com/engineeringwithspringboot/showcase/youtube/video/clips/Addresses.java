package com.engineeringwithspringboot.showcase.youtube.video.clips;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.youtube.video.VideoProperties;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Where a clip's files are watched: addresses at the edge, signed for one clip and a few hours (contracts/edge.md). MD5 is
 * all that nginx's module knows. An address is a permission: it belongs in an answer, never in a log.
 */
@Component
public class Addresses {

    static final Duration VALID = Duration.ofHours(6);
    private static final long STILL_STEP = Duration.ofMinutes(10).toSeconds();

    private final String base;
    private final String secret;

    Addresses(VideoProperties properties) {
        this.base = properties.watch().baseUrl().toString().replaceAll("/+$", "");
        this.secret = properties.watch().secret();
    }

    /** {@code expires} in whole seconds. */
    String of(UUID clip, String file, Instant expires) {
        return base + "/v/" + token(clip, expires) + "/" + expires.getEpochSecond() + "/" + clip + "/" + file;
    }

    /**
     * A clip's picture. The page asks for the shelf every few seconds, and a new address would make the browser load the
     * same picture again, so this one stays the same for 10 minutes. It is valid for 6 hours and up to 10 minutes more.
     */
    public String still(Clip clip) {
        var atLeast = Instant.now().plus(VALID).getEpochSecond();
        return of(clip.id(), clip.published().still(),
                Instant.ofEpochSecond(Math.ceilDiv(atLeast, STILL_STEP) * STILL_STEP));
    }

    private String token(UUID clip, Instant expires) {
        try {
            var digest = MessageDigest.getInstance("MD5")
                    .digest((expires.getEpochSecond() + "/" + clip + " " + secret).getBytes(UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
