package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import org.springframework.stereotype.Component;

/**
 * On whose behalf the gateway calls: {@code X-User-Id}, a user id or {@code operator}. The gateway has looked at the role;
 * this service looks again, and it alone knows whether there is such a person. Without the header the request is a 400.
 */
@Component
class Callers {

    static final String USER = "X-User-Id";

    private static final String OPERATOR = "operator";

    private final Accounts accounts;

    Callers(Accounts accounts) {
        this.accounts = accounts;
    }

    Account person(String userId) {
        if (userId.equals(OPERATOR)) {
            throw new Refused(Code.WRONG_ROLE, "the operator has no wallet");
        }
        return accounts.ofUser(userId).orElseThrow(() -> new Refused(Code.PERSON_UNKNOWN, "nobody has this account any more"));
    }

    void operator(String userId) {
        if (!userId.equals(OPERATOR)) {
            throw new Refused(Code.WRONG_ROLE, "only the operator sees the books");
        }
    }
}
