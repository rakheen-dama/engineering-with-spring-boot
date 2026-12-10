package com.engineeringwithspringboot.apidesign.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.Statements;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 10's trade-off between the two that pass: a shared session costs a lookup per request and can be
 * revoked at once; a JWT costs no lookup and stays valid until it expires (5 minutes in this realm), logout or not.
 */
@ApiDesignTest
class SessionTradeOffTest {

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired Statements statements;

    @Test
    void aSharedSessionCostsOneLookupPerRequestAndLogoutIsImmediate() {
        var cookie = StatelessContractTest.cookieLogin(api, tokens, "jdbc");
        statements.reset();
        for (int i = 0; i < 10; i++) assertThat(api.get("/bookings", cookie).status()).isEqualTo(200);
        assertThat(statements.reading("api_sessions")).as("session lookups for 10 requests").isEqualTo(10);

        api.delete("/sessions", cookie);

        assertThat(api.get("/bookings", cookie).status()).as("the request after logging out").isEqualTo(401);
    }

    @Test
    void aSessionCannotOpenAnotherSession() {
        var cookie = StatelessContractTest.cookieLogin(api, tokens, "jdbc");

        assertThat(api.post("/sessions?session=jdbc", null, cookie).status()).isEqualTo(403);
    }

    @Test
    void aJwtCostsNoLookupAndOutlivesLogout() {
        var token = Api.bearer(tokens.fresh("alice"));
        statements.reset();
        for (int i = 0; i < 10; i++) assertThat(api.get("/bookings", token).status()).isEqualTo(200);
        assertThat(statements.reading("api_sessions")).as("session lookups for 10 requests").isZero();

        api.delete("/sessions", token);

        assertThat(api.get("/bookings", token).status()).as("the request after 'logging out'").isEqualTo(200);
    }
}
