package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The dashboard's sign-in: sessions, CSRF, roles, guessing. */
class SessionsTest extends EdgeTest {

    @BeforeEach
    void forgetAttempts() {
        Set<String> counts = redis.keys("copperbell:sign-in:*");
        redis.delete(counts);
    }

    @Test
    void signInWhoAmIAndSignOut() {
        var demo = new Browser(port);
        assertRefused(demo.get("/api/session"), 401, "not-signed-in");
        assertThat(demo.cookies).containsOnlyKeys("XSRF-TOKEN");

        var signIn = demo.signIn("demo", "demo-password");
        var me = "{\"username\":\"demo\",\"role\":\"merchant\",\"merchant\":{\"id\":\"m_demo\",\"name\":\"Demo Mugs\"}}";
        assertThat(signIn.body()).isEqualTo(me);
        assertThat(demo.get("/api/session").body()).isEqualTo(me);
        assertThat(signIn.headers().allValues("Set-Cookie"))
                .anySatisfy(c -> assertThat(c).startsWith("COPPERBELL_SESSION=").contains("HttpOnly")
                        .contains("SameSite=Strict").contains("Path=/").doesNotContain("Secure"))
                .anySatisfy(c -> assertThat(c).startsWith("XSRF-TOKEN=").doesNotContain("HttpOnly")
                        .contains("SameSite=Strict"));

        var stolen = new Browser(port);
        stolen.cookies.putAll(demo.cookies);
        assertThat(demo.send("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
        assertThat(demo.cookies).doesNotContainKey(Browser.SESSION);
        assertRefused(stolen.get("/api/payments"), 401, "not-signed-in");
        assertRefused(demo.send("DELETE", "/api/session", null), 401, "not-signed-in");
    }

    @Test
    void theOperatorHasNoMerchant() {
        assertThat(Browser.signedIn(port, "operator").get("/api/session").body())
                .isEqualTo("{\"username\":\"operator\",\"role\":\"operator\",\"merchant\":null}");
    }

    /** Fixation: an attacker's session planted in the browser, or a made-up id, isn't the one the victim ends up with. */
    @Test
    void theSessionIdChangesAtSignIn() {
        var browser = Browser.signedIn(port, "other");
        var planted = browser.cookies.get(Browser.SESSION);
        assertThat(browser.signIn("demo", "demo-password").statusCode()).isEqualTo(200);
        assertThat(browser.cookies.get(Browser.SESSION)).isNotEqualTo(planted);

        var attacker = new Browser(port);
        attacker.cookies.put(Browser.SESSION, planted);
        assertRefused(attacker.get("/api/session"), 401, "not-signed-in");

        var madeUp = new Browser(port);
        madeUp.cookies.put(Browser.SESSION, "bWFkZS11cA==");
        madeUp.signIn("demo", "demo-password");
        assertThat(madeUp.cookies.get(Browser.SESSION)).isNotEqualTo("bWFkZS11cA==");
    }

    @Test
    void aSessionIsInRedisWithTheUsernameOnlyAndEndsAfterEightHoursWithoutUse() {
        redis.delete(redis.keys("copperbell:session:*"));
        Browser.signedIn(port, "demo");

        var sessions = redis.keys("copperbell:session:*");
        assertThat(sessions).hasSize(1);
        var key = sessions.iterator().next();
        assertThat(redis.opsForHash().keys(key)).containsExactlyInAnyOrder("creationTime", "lastAccessedTime",
                "maxInactiveInterval", "sessionAttr:username");
        assertThat(redis.getExpire(key)).isBetween(8 * 3600 - 10L, 8 * 3600L);
    }

    @Test
    void aChangeWithoutTheCsrfTokenIsRefused() {
        var demo = Browser.signedIn(port, "demo");
        for (var method : List.of("POST", "PUT", "DELETE", "PATCH")) {
            assertRefused(demo.send(demo.request(method, "/api/webhook-endpoints", "{}")), 403, "csrf");
            assertRefused(demo.send(demo.request(method, "/api/webhook-endpoints", "{}")
                    .header("X-XSRF-TOKEN", "guess")), 403, "csrf");
        }
        // only the header counts: a form on another page could send a parameter
        assertRefused(demo.send(demo.request("POST", "/api/webhook-endpoints?_csrf=" + demo.cookies.get("XSRF-TOKEN"),
                "{}")), 403, "csrf");
        assertThat(SERVICES.received).isEmpty();

        var anonymous = new Browser(port);
        assertRefused(anonymous.send(anonymous.request("POST", "/api/session",
                "{\"username\":\"demo\",\"password\":\"demo-password\"}")), 403, "csrf");
        assertThat(anonymous.cookies).doesNotContainKey(Browser.SESSION);
    }

    @Test
    void aFailedSignInDoesNotSayWhichOfTheTwoWasWrong() {
        var browser = new Browser(port);
        var wrongPassword = browser.signIn("demo", "wrong");
        var noSuchUser = browser.signIn("nobody", "wrong");

        assertRefused(wrongPassword, 401, "bad-credentials");
        assertThat(noSuchUser.statusCode()).isEqualTo(401);
        assertThat(noSuchUser.body()).isEqualTo(wrongPassword.body());
        assertThat(browser.cookies).doesNotContainKey(Browser.SESSION);
        assertRefused(browser.signIn("demo", ""), 401, "bad-credentials");
        assertRefused(browser.signIn("demo", "x".repeat(129)), 400, "invalid-request");
    }

    /** Fifty guesses at once, the right password among the late ones: ten are looked at, whoever the username is. */
    @Test
    void guessingIsThrottledEvenAllAtOnce() throws Exception {
        for (var username : List.of("demo", "nobody")) {
            var together = new CountDownLatch(1);
            var refusals = new ArrayList<Future<String>>();
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < 50; i++) {
                    var browser = new Browser(port);
                    browser.get("/api/session");
                    refusals.add(workers.submit(() -> {
                        together.await();
                        var answer = browser.send("POST", "/api/session",
                                "{\"username\":\"" + username + "\",\"password\":\"guess\"}");
                        if (answer.statusCode() == 429) {
                            assertRefused(answer, 429, "too-many-attempts");
                            assertThat(answer.headers().firstValue("Retry-After")).hasValue("60");
                            return "held up";
                        }
                        assertRefused(answer, 401, "bad-credentials");
                        return "looked at";
                    }));
                }
                together.countDown();
            }
            int lookedAt = 0;
            for (var refusal : refusals) {
                lookedAt += refusal.get().equals("looked at") ? 1 : 0;
            }
            assertThat(lookedAt).as(username).isEqualTo(10);
        }
        assertRefused(new Browser(port).signIn("demo", "demo-password"), 429, "too-many-attempts");
        assertThat(new Browser(port).signIn("other", "other-password").statusCode())
                .as("another account isn't held up").isEqualTo(200);
        assertThat(redis.keys("copperbell:sign-in:*"))
                .allSatisfy(key -> assertThat(redis.getExpire(key)).isBetween(1L, 60L));
    }

    @Test
    void aRightPasswordClearsTheCount() {
        for (int round = 0; round < 3; round++) {
            var browser = new Browser(port);
            for (int i = 0; i < 6; i++) {
                assertRefused(browser.signIn("demo", "wrong"), 401, "bad-credentials");
            }
            assertThat(browser.signIn("demo", "demo-password").statusCode()).isEqualTo(200);
        }
    }

    /** The dashboard polls: a call can still be under way when its user signs out in another tab. */
    @Test
    void aCallUnderWayWhenItsUserSignsOutIsNotAnError() throws Exception {
        var demo = Browser.signedIn(port, "demo");
        var otherTab = new Browser(port);
        otherTab.cookies.putAll(demo.cookies);
        var arrived = new CountDownLatch(1);
        var goOn = new CountDownLatch(1);
        SERVICES.answer("payment-service", exchange -> {
            arrived.countDown();
            try {
                goOn.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Services.json(exchange, 200, "{}");
        });
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var underWay = workers.submit(() -> demo.get("/api/payments"));
            try {
                assertThat(arrived.await(10, TimeUnit.SECONDS)).as("the call was forwarded").isTrue();
                assertThat(otherTab.send("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
            } finally {
                goOn.countDown();
            }

            assertRefused(underWay.get(), 401, "not-signed-in");
        }
        assertThat(redis.hasKey(storedAs(demo))).isFalse();
    }

    /** The cookie is the session's id in base64. */
    private static String storedAs(Browser browser) {
        return "copperbell:session:sessions:" + new String(Base64.getDecoder().decode(browser.cookies.get(Browser.SESSION)));
    }

    /** Redis won't delete: whoever wanted to sign out must be able to try again, and the cookie is what it takes. */
    @Test
    void aSignOutThatFailedCanBeRepeated() throws Exception {
        var demo = Browser.signedIn(port, "demo");
        redisUser("-del");
        try {
            assertRefused(demo.send("DELETE", "/api/session", null), 503, "auth-unavailable");
            assertThat(demo.cookies).as("the cookie is kept").containsKey(Browser.SESSION);
            assertRefused(demo.signIn("demo", "demo-password"), 503, "auth-unavailable");
            assertThat(demo.cookies).as("a sign-in ends the old session too").containsKey(Browser.SESSION);
        } finally {
            redisUser("+del");
        }
        var copy = new Browser(port);
        copy.cookies.putAll(demo.cookies);
        assertThat(demo.send("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
        assertRefused(copy.get("/api/payments"), 401, "not-signed-in");
    }

    private static void redisUser(String rule) throws Exception {
        assertThat(REDIS.execInContainer("redis-cli", "-a", REDIS_PASSWORD, "ACL", "SETUSER", "default", rule).getStdout())
                .contains("OK");
    }

    /** What a call leaves behind that saves its session just after the sign-out deleted it. */
    @Test
    void halfASessionIsNone() {
        var demo = Browser.signedIn(port, "demo");
        var session = storedAs(demo);
        redis.opsForHash().delete(session, "creationTime", "maxInactiveInterval", "sessionAttr:username");
        assertThat(redis.hasKey(session)).isTrue();

        assertRefused(demo.get("/api/payments"), 401, "not-signed-in");
        assertThat(redis.hasKey(session)).as("and it is gone").isFalse();
    }
}
