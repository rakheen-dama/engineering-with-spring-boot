package com.engineeringwithspringboot.showcase.youtube.gateway;

import com.engineeringwithspringboot.showcase.youtube.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who is calling. <b>A stand-in for a sign-in:</b> it believes the {@code X-Acting-As} header, so whoever can open the page
 * can act as anyone. It is off unless {@code DEMO_PEOPLE} is true, and then nobody is anybody. Nothing else in Benchreel
 * looks at that header: for production, replace this class with one that checks a token from an identity provider.
 */
@Component
class PeopleSwitcher {

    static final String HEADER = "X-Acting-As";

    private static final Pattern PERSON = Pattern.compile("[a-z]{2,20}");

    private final boolean on;

    PeopleSwitcher(GatewayProperties properties) {
        this.on = properties.people();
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
            throw new Refused(Code.NOT_SIGNED_IN, "the switcher is off, and there is no other sign-in");
        }
        return access == Access.SWITCHER_ON ? Optional.empty() : Optional.of(chosen(request));
    }

    private static String chosen(HttpServletRequest request) {
        var sent = Collections.list(request.getHeaders(HEADER));
        if (sent.size() != 1 || !PERSON.matcher(sent.getFirst()).matches()) {
            throw new Refused(Code.NOT_SIGNED_IN, "choose who you are first (the " + HEADER + " header)");
        }
        return sent.getFirst();
    }
}
