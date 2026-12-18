package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.gateway.support.Refused.Code;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Who is calling, and whether they may. <b>A stand-in for a sign-in:</b> it believes the {@code X-Acting-As} header, so
 * whoever can open the page can act as anyone. It is off unless {@code DEMO_ACCOUNT_SWITCHER} is true, and then nobody is
 * anybody. Nothing else in Pennywell looks at that header: for production, replace this class with one that checks a
 * token from an identity provider.
 */
@Component
class AccountSwitcher {

    static final String HEADER = "X-Acting-As";

    private static final String OPERATOR = "operator";
    private static final Pattern USER_ID = Pattern.compile("usr_[0-9A-Za-z]{24}");

    private final boolean on;

    AccountSwitcher(GatewayProperties properties) {
        this.on = properties.accountSwitcher();
    }

    /**
     * Whom the request is on behalf of: a user id or {@code operator}, or nobody where the route doesn't ask.
     *
     * @throws Refused if the route isn't for them
     */
    Optional<String> caller(HttpServletRequest request, Access access) {
        if (access == Access.OPEN) {
            return Optional.empty();
        }
        if (!on) {
            throw new Refused(Code.NOT_SIGNED_IN, "the account switcher is off, and there is no other sign-in");
        }
        if (access == Access.SWITCHER_ON) {
            return Optional.empty();
        }
        var caller = chosen(request);
        if (caller.equals(OPERATOR) != (access == Access.OPERATOR)) {
            throw new Refused(Code.WRONG_ROLE, access == Access.OPERATOR
                    ? "only the operator may see this" : "the operator has no account of their own");
        }
        return Optional.of(caller);
    }

    private static String chosen(HttpServletRequest request) {
        var sent = Collections.list(request.getHeaders(HEADER));
        if (sent.size() != 1 || !sent.getFirst().equals(OPERATOR) && !USER_ID.matcher(sent.getFirst()).matches()) {
            throw new Refused(Code.NOT_SIGNED_IN, "choose who you are first (the " + HEADER + " header)");
        }
        return sent.getFirst();
    }
}
