package com.engineeringwithspringboot.showcase.youtube.gateway.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.youtube.gateway.GatewayProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The UI's Content-Security-Policy: scripts from its own files only, nobody may frame it. Its script may talk to two other
 * addresses, the upload door and the edge; hls.js hands the video element a {@code blob:}, and works in a worker from one. The page has
 * a small script of its own (the theme, before the first paint); it is allowed by its hash, taken from the page in this jar,
 * so it can't go stale. Inline styles are allowed: the component library sets them.
 */
@Component
public class PagePolicy {

    private static final Pattern INLINE_SCRIPT =
            Pattern.compile("<script(?![^>]*\\ssrc=)[^>]*>(.*?)</script>", Pattern.DOTALL);

    private final String directives;

    PagePolicy(GatewayProperties gateway) {
        var scripts = new StringBuilder("script-src 'self'");
        var inline = INLINE_SCRIPT.matcher(page());
        while (inline.find()) {
            scripts.append(" 'sha256-").append(hash(inline.group(1))).append("'");
        }
        this.directives = "default-src 'self'; " + scripts + "; style-src 'self' 'unsafe-inline'; "
                + "img-src 'self' data: " + gateway.watchBaseUrl() + "; media-src 'self' blob:; worker-src 'self' blob:; "
                + "connect-src 'self' " + gateway.uploadBaseUrl() + " " + gateway.watchBaseUrl() + "; font-src 'self' data:; "
                + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";
    }

    public String directives() {
        return directives;
    }

    /** Empty when the UI wasn't built into this jar. */
    private static String page() {
        var page = new ClassPathResource("static/index.html");
        try {
            return page.exists() ? page.getContentAsString(UTF_8) : "";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String hash(String script) {
        try {
            return Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(script.getBytes(UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
