package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Held;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Opening accounts, the switcher's list, finding somebody, and whose request it is. */
class PeopleTest extends ApiTest {

    @Test
    void anAccountOpensEmptyAndItsHandleIsTaken() {
        var handle = handle("cafe");
        var body = "{\"handle\":\"" + handle + "\",\"name\":\"Chloe's Café\",\"kind\":\"shop\"}";

        var opened = api.post("/api/people", null, null, body);

        assertThat(opened.status()).isEqualTo(201);
        assertThat(opened.get("/name")).isEqualTo("Chloe's Café");
        assertThat(opened.get("/kind")).isEqualTo("shop");
        var wallet = api.get("/api/wallet", opened.get("/userId"));
        assertThat(wallet.get("/handle")).isEqualTo(handle);
        assertThat(wallet.number("/balance")).isZero();
        assertThat(wallet.number("/onHold")).isZero();
        assertRefused(api.post("/api/people", null, null, body), 409, "handle-taken");
    }

    @Test
    void oneOfFiveWhoWantAHandleAtOnceGetsIt() {
        var handle = handle("five");

        var answers = Together.run(5, i -> api.post("/api/people", null, null,
                "{\"handle\":\"" + handle + "\",\"name\":\"Somebody\",\"kind\":\"person\"}").status());

        assertThat(answers).containsExactlyInAnyOrder(201, 409, 409, 409, 409);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "{\"name\":\"A\",\"kind\":\"person\"}|handle", "{\"handle\":\"Ada\",\"name\":\"A\",\"kind\":\"person\"}|handle",
            "{\"handle\":\"ab\",\"name\":\"A\",\"kind\":\"person\"}|handle",
            "{\"handle\":\"sys:funding\",\"name\":\"A\",\"kind\":\"person\"}|handle",
            "{\"handle\":\"ada-1\\n\",\"name\":\"A\",\"kind\":\"person\"}|handle",
            "{\"handle\":\"ada-1\",\"name\":\"  \",\"kind\":\"person\"}|name",
            "{\"handle\":\"ada-1\",\"name\":\"a\\u0000b\",\"kind\":\"person\"}|name",
            "{\"handle\":\"ada-1\",\"name\":7,\"kind\":\"person\"}|name",
            "{\"handle\":\"ada-1\",\"name\":\"A\",\"kind\":\"wallet\"}|kind", "{\"handle\":\"ada-1\",\"name\":\"A\"}|kind",
            "{\"handle\":\"ada-1\",\"name\":\"A\",\"kind\":\"person\",\"balance\":5}|balance"})
    void whatIsWrongIsNamed(String body, String field) {
        var reply = api.post("/api/people", null, null, body);

        assertRefused(reply, 400, "invalid-request");
        assertThat(reply.get("/errors/0/field")).isEqualTo(field);
        assertThat(reply.text()).doesNotContain("sys:funding");
    }

    @Test
    void aNameMayHaveEightyCharactersWhateverTheyAre() {
        assertThat(named("😀".repeat(80)).status()).isEqualTo(201);
        assertRefused(named("😀".repeat(81)), 400, "invalid-request");
        assertThat(named("half of one: \\ud83d").status()).as("a broken character isn't our failure").isLessThan(500);
    }

    private Reply named(String name) {
        return api.post("/api/people", null, null, "{\"handle\":\"" + handle("n") + "\",\"name\":\"" + name + "\",\"kind\":\"person\"}");
    }

    @Test
    void theSwitcherListsTheNewestAndTheExactMatchFirst() {
        var mine = handle("sw");
        for (var suffix : List.of("", "-a", "-b")) {
            open(mine + suffix);
        }

        assertThat(handles("?q=" + mine)).containsExactly(mine, mine + "-b", mine + "-a");
        assertThat(handles("")).startsWith(mine + "-b", mine + "-a", mine);
        assertThat(api.get("/api/switcher/people?q=" + mine, null).get("/items/0/userId")).startsWith("usr_");
        assertThat(handles("?q=%25")).as("not a wildcard").isEmpty();
        assertThat(handles("?q=sys")).as("the wallet's own accounts aren't people").isEmpty();
        assertRefused(api.get("/api/switcher/people?q=" + "a".repeat(31), null), 400, "invalid-request");
        assertRefused(api.get("/api/switcher/people?q=%00", null), 400, "invalid-request");
    }

    @Test
    void theCrowdsCustomersAreLeftOutUnlessAskedFor() {
        var customer = handle("crowd-x");
        open(customer);

        assertThat(handles("")).isNotEmpty().noneMatch(handle -> handle.startsWith("crowd-"));
        assertThat(handles("?q=crowd")).noneMatch(handle -> handle.startsWith("crowd-"));
        assertThat(handles("?q=" + customer)).containsExactly(customer);
    }

    @Test
    void theListStopsAtFifty() {
        var beginning = handle("many").substring(0, 20);
        for (int i = 0; i < 51; i++) {
            open(beginning + "-" + i);
        }
        assertThat(handles("?q=" + beginning)).hasSize(50).doesNotContain(beginning + "-0");
    }

    private void open(String handle) {
        assertThat(api.post("/api/people", null, null, "{\"handle\":\"" + handle + "\",\"name\":\"Somebody\",\"kind\":\"person\"}")
                .status()).isEqualTo(201);
    }

    private List<String> handles(String query) {
        return StreamSupport.stream(api.get("/api/switcher/people" + query, null).json().get("items").spliterator(), false)
                .map(item -> item.get("handle").asString()).toList();
    }

    @Test
    void somebodyIsFoundByHandleWithoutTheirUserId() {
        var ada = person("Ada");
        var ben = person("Ben");

        var found = api.get("/api/people/" + ben.handle(), ada.userId());

        assertThat(found.get("/name")).isEqualTo("Ben");
        assertThat(found.text()).doesNotContain(ben.userId(), ben.account());
        for (var nobody : List.of("nobody-here", "Ada", "a", "sys:funding", "%20")) {
            assertRefused(api.get("/api/people/" + nobody, ada.userId()), 404, "not-found");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/wallet", "/api/movements", "/api/movements/mv_0123456789abcdefABCDEFgh", "/api/outbox",
            "/api/people/somebody"})
    void aPersonsPathsWantAPerson(String path) {
        assertRefused(api.get(path, "operator"), 403, "wrong-role");
        assertRefused(api.get(path, "usr_0123456789abcdefABCDEFgh"), 401, "person-unknown");
        var missing = api.get(path, null);
        assertRefused(missing, 400, "invalid-request");
        assertThat(missing.get("/errors/0/field")).isEqualTo("X-User-Id");
    }

    @Test
    void theBooksWantTheOperator() {
        var ada = person("Ada");
        for (var path : List.of("/api/books/ledger", "/api/%62ooks/ledger")) {
            assertRefused(api.get(path, ada.userId()), 403, "wrong-role");
        }
        assertRefused(api.post("/api/books/ledger", ada.userId(), null, null), 403, "wrong-role");
        assertRefused(api.call("GET", "/%69nternal/totals", null, Api.headers(GATEWAY, null, null)), 403, "caller-not-allowed");
    }

    /** One connection broken in the middle of a request: an honest answer, and the next request works. */
    @Test
    void aDatabaseThatGoesAwayIsNotOurBug() throws Exception {
        var ada = person("Ada", 1_000);
        var ben = person("Ben");
        var key = key();
        try (var _ = Held.outbox()) {
            var request = Together.start(1, i -> pay(ada, ben, 400, key));
            Held.awaitWaiting(1);
            Held.killWaiting();
            var reply = Together.results(request).getFirst();
            assertRefused(reply, 503, "database-unavailable");
            assertThat(reply.response().headers().firstValue("Retry-After")).isPresent();
        }
        assertThat(pay(ada, ben, 400, key).status()).as("nothing had moved, and the key is good").isEqualTo(201);
        assertThat(balance(ada)).isEqualTo(600);
    }
}
