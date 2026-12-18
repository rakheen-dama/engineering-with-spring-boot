package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.StubNetwork;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.TestCards;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * One card number per way a charge can go, looked for afterwards in the log, the spans and every row of every table. Each
 * search also has to find what is known to be there, so an empty one can't pass.
 */
@ExtendWith(OutputCaptureExtension.class)
class CardNumberNowhereTest extends VaultTest {

    @Test
    void theNumberIsInNoLogNoSpanAndNoTable(CapturedOutput output) {
        var numbers = new ArrayList<String>();
        var references = new ArrayList<String>();
        for (var reply : List.<StubNetwork.Reply>of(StubNetwork.APPROVE, StubNetwork.DECLINE, StubNetwork.SILENCE,
                StubNetwork.BREAK,
                // A network that quotes the request back, in an error and in an answer nobody can read.
                (exchange, request) -> StubNetwork.answer(exchange, 500, request.toString()),
                (exchange, request) -> StubNetwork.answer(exchange, 200, request.toString()),
                (exchange, request) -> StubNetwork.answer(exchange, 200, request.get("pan").asString()))) {
            NETWORK.replies(reply);
            numbers.add(TestCards.fresh());
            references.add(reference());
            var answer = charge(token(numbers.getLast()), references.getLast());
            assertThat(answer.body().toString()).doesNotContain(numbers.getLast());
        }
        for (var plaintext : List.of("{\"number\":%s}", "{\"%s\":1}", "\"%s\"", "%s", "{\"number\":\"%s\",\"expMonth\":\"%<s\"}",
                "{\"number\":\"%s\",\"expMonth\":13,\"expYear\":2040,\"cvc\":\"%<s\",\"issuedAt\":" + now() + "}")) {
            numbers.add(TestCards.fresh());
            assertThat(tokenize(String.format(plaintext, numbers.getLast())).body().toString()).doesNotContain(numbers.getLast());
        }
        for (var body : List.of("{\"card\":{\"number\":\"%s\"}}", "{\"%s\":1}", "{\"encryptedCard\":%s}", "%s x",
                "{\"encryptedCard\":{\"version\":1,\"keyId\":\"%s\",\"ciphertext\":\"%<s\"}}",
                "{\"encryptedCard\":{\"version\":%s,\"keyId\":\"k\",\"ciphertext\":\"c\"}}")) {
            numbers.add(TestCards.fresh());
            var answer = post("/v1/tokens", GATEWAY, MERCHANT, String.format(body, numbers.getLast()));
            assertThat(answer.status()).isEqualTo(400);
            assertThat(answer.body().toString()).doesNotContain(numbers.getLast());
        }

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> Spans.FINISHED.stream()
                .filter(s -> s.contains("/internal/authorizations")).count() >= references.size());
        var log = output.getAll();
        var spans = String.join("\n", Spans.FINISHED);
        var tables = everyRow();
        assertThat(log).contains(references);
        assertThat(spans).contains("/v1/tokens", "/authorizations");
        assertThat(tables).contains(references);
        for (var number : numbers) {
            for (var form : List.of(number, TestCards.grouped(number), hex(number))) {
                assertThat(log).doesNotContain(form);
                assertThat(spans).doesNotContain(form);
                assertThat(tables).doesNotContain(form);
            }
        }
    }

    /** The second wall: someone logs one after all. */
    @Test
    void aNumberThatIsLoggedComesOutMasked(CapturedOutput output) {
        var number = TestCards.fresh();

        LoggerFactory.getLogger("anything").warn("number={} grouped {}", number, TestCards.grouped(number),
                new IllegalStateException("could not parse " + number));

        assertThat(output.getAll()).contains("number=[card number] grouped [card number]", "could not parse [card number]")
                .doesNotContain(number, TestCards.grouped(number));
    }

    private String everyRow() {
        var rows = new StringBuilder();
        for (var table : jdbc.sql("SELECT tablename FROM pg_tables WHERE schemaname = 'public'").query(String.class).list()) {
            jdbc.sql("SELECT t::text FROM \"" + table + "\" t").query(String.class).list()
                    .forEach(row -> rows.append(table).append(": ").append(row).append('\n'));
        }
        return rows.toString();
    }

    private static String hex(String number) {
        return HexFormat.of().formatHex(number.getBytes(StandardCharsets.UTF_8));
    }
}
