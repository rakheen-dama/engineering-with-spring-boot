package com.engineeringwithspringboot.showcase.strava.gateway;

import com.engineeringwithspringboot.showcase.strava.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.strava.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who is calling. <b>A stand-in for a sign-in:</b> it believes the {@code X-Acting-As} header, so whoever can open the page
 * can act as anyone. It is off unless {@code DEMO} is true, and then nobody is anybody. Nothing else in Fellmark looks
 * at that header: for production, replace this class with one that checks a token from an identity provider.
 */
@Component
class AthleteSwitcher {

    static final String HEADER = "X-Acting-As";

    private static final Pattern ATHLETE = Pattern.compile("[a-z][a-z0-9-]{1,31}");

    private final boolean on;

    AthleteSwitcher(GatewayProperties properties) {
        this.on = properties.demo();
    }

    /**
     * Whom the request is on behalf of, or nobody where the route doesn't ask.
     *
     * @throws Refused if the route needs somebody and nobody was chosen
     */
    Optional<String> caller(HttpServletRequest request, Access access) {
        if (access == Access.OPEN) {
            return Optional.empty();
        }
        if (!on) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        return access == Access.DEMO ? Optional.empty() : Optional.of(chosen(request));
    }

    private static String chosen(HttpServletRequest request) {
        var sent = Collections.list(request.getHeaders(HEADER));
        if (sent.size() != 1 || !ATHLETE.matcher(sent.getFirst()).matches()) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        return sent.getFirst();
    }
}
