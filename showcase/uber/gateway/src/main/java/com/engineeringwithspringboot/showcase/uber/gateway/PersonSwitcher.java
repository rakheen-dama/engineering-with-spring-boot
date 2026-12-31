package com.engineeringwithspringboot.showcase.uber.gateway;

import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.uber.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who is calling. <b>A stand-in for a sign-in:</b> it believes the {@code X-Acting-As} header, so whoever can open the page
 * can act as anyone. It is off unless {@code DEMO} is true, and then nobody is anybody. Nothing else in Kerbline looks
 * at that header: for production, replace this class with one that checks a token from an identity provider.
 */
@Component
class PersonSwitcher {

    static final String HEADER = "X-Acting-As";

    /** A token would carry it as a claim. */
    private static final String DISPATCHER = "gwen";
    private static final Pattern PERSON = Pattern.compile("[a-z][a-z0-9-]{1,31}");

    private final boolean on;

    PersonSwitcher(GatewayProperties properties) {
        this.on = properties.demo();
    }

    /**
     * Whom the request is on behalf of, or nobody where the route doesn't ask.
     *
     * @throws Refused if the route needs somebody and nobody was chosen, or needs the dispatcher and it is somebody else
     */
    Optional<String> caller(HttpServletRequest request, Access access) {
        if (access == Access.OPEN) {
            return Optional.empty();
        }
        if (!on) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        var person = chosen(request);
        if (access == Access.DISPATCHER && !person.equals(DISPATCHER)) {
            throw new Refused(Code.DISPATCHERS_ONLY);
        }
        return Optional.of(person);
    }

    private static String chosen(HttpServletRequest request) {
        var sent = Collections.list(request.getHeaders(HEADER));
        if (sent.size() != 1 || !PERSON.matcher(sent.getFirst()).matches()) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        return sent.getFirst();
    }
}
