package com.engineeringwithspringboot.apidesign.session;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import com.engineeringwithspringboot.apidesign.errors.ApiException;
import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /sessions?session=memory|jdbc} with a bearer token: trade it for a session cookie (the classic web
 * login). {@code DELETE /sessions}: log out. With {@code jwt} there is nothing to log out of on the server.
 */
@RestController
class SessionController {

    static final Duration TTL = Duration.ofHours(1);

    private final Map<String, SessionStore> stores;

    SessionController(Map<String, SessionStore> stores) {
        this.stores = stores;
    }

    @PostMapping("/sessions")
    ResponseEntity<Map<String, Object>> login(@RequestParam(name = SessionStore.PARAMETER) String store) {
        var sessions = stores.get(store);
        if (sessions == null) throw ApiException.badRequest("UNKNOWN_STRATEGY", "Unknown session store: " + store);
        // Only a token can open a session: a cookie that could mint more cookies would outlive its own revocation.
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken)) {
            throw ApiException.forbidden();
        }
        var caller = Caller.current();
        var cookie = new SessionCookie(store, sessions.create(caller, TTL));
        return ResponseEntity.status(201).header(HttpHeaders.SET_COOKIE, cookie.header())
                .body(Map.of("user", caller.name(), "store", store));
    }

    @DeleteMapping("/sessions")
    ResponseEntity<Void> logout(HttpServletRequest request) {
        SessionCookie.from(request).ifPresent(cookie -> {
            var store = stores.get(cookie.store());
            if (store != null) store.revoke(cookie.id());
        });
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, SessionCookie.NAME + "=; Path=/; Max-Age=0").build();
    }
}
