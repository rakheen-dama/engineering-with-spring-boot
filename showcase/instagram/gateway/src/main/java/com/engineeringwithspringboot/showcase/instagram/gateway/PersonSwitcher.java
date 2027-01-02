package com.engineeringwithspringboot.showcase.instagram.gateway;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who is calling. <b>A stand-in for a sign-in:</b> it believes the {@code X-Acting-As} header, so whoever can open the page
 * can act as anyone. It is off unless {@code DEMO_PEOPLE} is true, and then nobody is anybody. Nothing else in Halfstop looks
 * at that header: for production, replace this class with one that checks a token from an identity provider.
 */
@Component
public class PersonSwitcher {

    /** Somebody one can act as. */
    public record Person(String id, String name) {
    }

    /** All of them. Known here, so that nobody has to be asked who may be down (contracts/README.md, "The people"). */
    public static final List<Person> PEOPLE = List.of(new Person("ana", "Ana"), new Person("ben", "Ben"), new Person("cleo", "Cleo"),
            new Person("dan", "Dan"), new Person("the-gallery", "The Gallery"));

    static final String HEADER = "X-Acting-As";

    private static final Pattern PERSON = Pattern.compile("[a-z][a-z0-9-]{1,31}");

    private final boolean on;

    PersonSwitcher(GatewayProperties properties) {
        this.on = properties.demoPeople();
    }

    /**
     * Whom the request is on behalf of, or nobody where the route doesn't ask.
     *
     * @throws Refused if the route needs somebody and nobody was chosen, or somebody who isn't there
     */
    Optional<String> caller(HttpServletRequest request, Access access) {
        if (access == Access.OPEN) {
            return Optional.empty();
        }
        if (!on) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        return Optional.of(chosen(request));
    }

    private static String chosen(HttpServletRequest request) {
        var sent = Collections.list(request.getHeaders(HEADER));
        if (sent.size() != 1 || !PERSON.matcher(sent.getFirst()).matches()) {
            throw new Refused(Code.NOT_SIGNED_IN);
        }
        if (PEOPLE.stream().noneMatch(person -> person.id().equals(sent.getFirst()))) {
            throw new Refused(Code.PERSON_UNKNOWN);
        }
        return sent.getFirst();
    }
}
