package com.engineeringwithspringboot.apidesign.security;

import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who is calling, whichever way they proved it (Keycloak JWT, API key, session cookie). */
public record Caller(String name, Set<String> roles) {

    public static final String CUSTOMER = "customer";
    public static final String VENUE_MANAGER = "venue_manager";
    public static final String ADMIN = "admin";
    /** A reporting partner's program, with an API key. */
    public static final String PARTNER = "partner";
    /** One of our own services, with an API key (episode 4). */
    public static final String SERVICE = "service";

    public static final Caller ANONYMOUS = new Caller("anonymous", Set.of());

    public boolean is(String role) {
        return roles.contains(role);
    }

    public boolean anonymous() {
        return roles.isEmpty();
    }

    public static Caller current() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) return ANONYMOUS;
        var roles = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_")).map(a -> a.substring(5)).collect(Collectors.toUnmodifiableSet());
        return new Caller(auth.getName(), roles);
    }
}
