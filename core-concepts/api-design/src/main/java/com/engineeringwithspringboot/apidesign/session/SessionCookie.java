package com.engineeringwithspringboot.apidesign.session;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Optional;

/**
 * {@code SID=<store>.<session id>}: HttpOnly (no script reads it), SameSite=Strict (no other site sends it), Secure
 * (HTTPS only; browsers and curl treat localhost as secure).
 */
public record SessionCookie(String store, String id) {

    public static final String NAME = "SID";

    public String header() {
        return "%s=%s.%s; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=%d".formatted(NAME, store, id, 3600);
    }

    public static Optional<SessionCookie> from(HttpServletRequest request) {
        if (request.getCookies() == null) return Optional.empty();
        return Arrays.stream(request.getCookies()).filter(c -> c.getName().equals(NAME)).map(Cookie::getValue)
                .filter(v -> v.contains(".")).findFirst()
                .map(v -> new SessionCookie(v.substring(0, v.indexOf('.')), v.substring(v.indexOf('.') + 1)));
    }
}
