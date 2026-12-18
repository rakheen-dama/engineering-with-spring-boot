package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpRequestResponseHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;

/**
 * The login of {@code /api}: a session in Redis that holds the username and nothing else. Role and merchant are read
 * from the configuration on every request, so an account that is taken out of it is signed out at once.
 */
@Component
public class DashboardSession implements SecurityContextRepository {

    private static final String USERNAME = "username";

    private final Accounts accounts;
    private final SessionRepository<?> sessions;

    DashboardSession(Accounts accounts, SessionRepository<?> sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    /** Always a new session: an id someone planted in this browser before the sign-in is worth nothing after it. */
    void start(HttpServletRequest request, User user) {
        end(request);
        request.getSession(true).setAttribute(USERNAME, user.username());
    }

    /**
     * The stored session first. Were Redis to fail in {@code invalidate()}, the browser would lose its cookie all the same,
     * and with it the only way to end a session that a copy of the cookie still opens.
     */
    void end(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) {
            sessions.deleteById(session.getId());
            session.invalidate();
        }
    }

    @Override
    @SuppressWarnings("deprecation")   // loadDeferredContext, which is called instead, calls this when it has to
    public SecurityContext loadContext(HttpRequestResponseHolder holder) {
        var context = SecurityContextHolder.createEmptyContext();
        var session = holder.getRequest().getSession(false);
        if (session != null && session.getAttribute(USERNAME) instanceof String username) {
            accounts.find(username).ifPresent(user -> context.setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated(new Caller(user.username(), user.merchantId()),
                            null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role())))));
        }
        return context;
    }

    @Override
    public void saveContext(SecurityContext context, HttpServletRequest request, HttpServletResponse response) {
        // start() and end() are the only ways in and out
    }

    @Override
    public boolean containsContext(HttpServletRequest request) {
        var session = request.getSession(false);
        return session != null && session.getAttribute(USERNAME) != null;
    }
}
