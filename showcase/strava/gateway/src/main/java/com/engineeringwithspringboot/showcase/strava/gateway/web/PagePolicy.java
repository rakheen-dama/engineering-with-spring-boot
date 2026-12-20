package com.engineeringwithspringboot.showcase.strava.gateway.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The UI's Content-Security-Policy: scripts from its own files only, nobody may frame it, and it talks to nobody but this
 * address. {@code worker-src} is for the service worker that opens the app without a network. The page has a small script of
 * its own (the theme, before the first paint); it is allowed by its hash, taken from the page in this jar, so it can't go
 * stale. Inline styles and {@code data:} pictures are allowed: the component library and Swagger UI use them.
 */
@Component
class PagePolicy {

    private static final Pattern INLINE_SCRIPT =
            Pattern.compile("<script(?![^>]*\\ssrc=)[^>]*>(.*?)</script>", Pattern.DOTALL);

    private final String directives;

    PagePolicy() {
        var scripts = new StringBuilder("script-src 'self'");
        var inline = INLINE_SCRIPT.matcher(page());
        while (inline.find()) {
            scripts.append(" 'sha256-").append(hash(inline.group(1))).append("'");
        }
        this.directives = "default-src 'self'; " + scripts + "; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                + "connect-src 'self'; worker-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; "
                + "frame-ancestors 'none'";
    }

    String directives() {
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
