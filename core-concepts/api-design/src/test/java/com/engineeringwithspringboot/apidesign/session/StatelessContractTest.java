package com.engineeringwithspringboot.apidesign.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.AppInstance;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import java.util.ArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Episode 10: two instances behind one load balancer (round robin). After logging in on one, every request
 * succeeds on whichever instance it lands (bound: 0 failures in 10 alternating requests).
 */
@ApiDesignTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class StatelessContractTest {

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired ApplicationContext context;

    AppInstance other;

    /** Logs alice in on {@code where} and returns the headers her later requests carry. */
    protected abstract String[] login(Api where);

    @BeforeAll
    void startASecondInstance() {
        other = AppInstance.startLike(context);
    }

    @AfterAll
    void stopIt() {
        other.close();
    }

    @Test
    void anyInstanceServesAnyRequest() {
        var instances = new Api[] {api, api.at(other.port())};
        var credentials = login(instances[0]);
        var failed = new ArrayList<String>();

        for (int i = 0; i < 10; i++) {
            var reply = instances[i % 2].get("/bookings", credentials);
            if (reply.status() != 200) failed.add("request %d on instance %s: %d".formatted(i, i % 2 == 0 ? "A" : "B", reply.status()));
        }

        assertThat(failed).as("requests that failed after logging in on instance A").isEmpty();
    }

    /** Session stores: trade a token for a session cookie. */
    static String[] cookieLogin(Api where, Tokens tokens, String store) {
        var reply = where.post("/sessions?session=" + store, null, tokens.bearer("alice"));
        assertThat(reply.status()).as(reply.text()).isEqualTo(201);
        var cookie = reply.header("Set-Cookie");
        return new String[] {"Cookie", cookie.substring(0, cookie.indexOf(';'))};
    }
}
