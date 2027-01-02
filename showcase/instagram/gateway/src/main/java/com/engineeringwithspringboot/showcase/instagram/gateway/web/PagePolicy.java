package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.engineeringwithspringboot.showcase.instagram.gateway.GatewayProperties;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The UI's Content-Security-Policy: scripts from its own files only, nobody may frame it. Its script may talk to two other
 * addresses, the upload door and the edge, and to nobody else. hls.js fetches the pieces from the edge and hands the video
 * element a {@code blob:}; Safari plays them from the edge by itself; and a photo that was just chosen is shown as one. It may start a worker of its own, also from a {@code blob:}. The page has a small script of its own (the theme, before the
 * first paint); it is allowed by its hash, taken from the page in this jar, so it can't go stale. Inline styles and
 * {@code data:} pictures are allowed: the component library and Swagger UI use them.
 */
@Component
class PagePolicy {

    private static final Pattern INLINE_SCRIPT =
            Pattern.compile("<script(?![^>]*\\ssrc=)[^>]*>(.*?)</script>", Pattern.DOTALL);

    private final String directives;

    PagePolicy(GatewayProperties gateway) {
        var upload = origin(gateway.uploadBaseUrl());
        var media = origin(gateway.mediaBaseUrl());
        var scripts = new StringBuilder("script-src 'self'");
        var inline = INLINE_SCRIPT.matcher(page());
        while (inline.find()) {
            scripts.append(" 'sha256-").append(hash(inline.group(1))).append("'");
        }
        this.directives = "default-src 'self'; " + scripts + "; style-src 'self' 'unsafe-inline'; "
                + "img-src 'self' data: blob: " + media + "; media-src blob: " + media + "; "
                + "connect-src 'self' " + upload + " " + media + "; worker-src 'self' blob:; "
                + "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";
    }

    String directives() {
        return directives;
    }

    /** Without its path: a policy takes an address with one as exactly that file. */
    private static String origin(URI address) {
        if (address == null || address.getHost() == null) {
            throw new IllegalStateException("UPLOAD_BASE_URL and MEDIA_BASE_URL must be whole addresses");
        }
        return address.getScheme() + "://" + address.getRawAuthority();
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
