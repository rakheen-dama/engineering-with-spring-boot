package com.engineeringwithspringboot.apidesign.session;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** A session cookie authenticates the request if its store still knows the session. */
public class SessionFilter extends OncePerRequestFilter {

    private final Map<String, SessionStore> stores;

    public SessionFilter(Map<String, SessionStore> stores) {
        this.stores = stores;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SessionCookie.from(request).ifPresent(cookie -> {
            var store = stores.get(cookie.store());
            if (store == null) return;
            store.find(cookie.id()).ifPresent(caller -> SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(caller.name(), null,
                            caller.roles().stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList())));
        });
        chain.doFilter(request, response);
    }
}
