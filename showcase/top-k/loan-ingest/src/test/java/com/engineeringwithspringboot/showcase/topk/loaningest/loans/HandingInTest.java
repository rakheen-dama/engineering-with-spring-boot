package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.App.Reply;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Contract;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Together;
import java.net.http.HttpRequest;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** What a 202 stands for: contracts/events.md, "loans". */
class HandingInTest {

    private final App app = App.shared();
    private final String key = UUID.randomUUID().toString();

    @Test
    void everyLoanIsOnTheTopicOnceItIsAccepted() {
        var titles = App.titles(40);
        var before = Instant.now();
        var reply = app.handIn("desk-01", key, titles);
        assertThat(reply.status()).as(reply.text()).isEqualTo(202);
        var after = Instant.now();
        assertThat(reply.body().propertyNames()).containsExactlyInAnyOrder("accepted", "acceptedAt");
        assertThat(reply.body().required("accepted").asInt()).isEqualTo(40);
        assertThat(reply.body().required("acceptedAt").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");
        var acceptedAt = Instant.parse(reply.body().required("acceptedAt").asString());

        var records = recorded("desk-01");
        assertThat(records).extracting(ConsumerRecord::key).containsExactlyInAnyOrder(titles);
        var order = Arrays.asList(titles);
        records.stream().collect(Collectors.groupingBy(ConsumerRecord::partition)).values().forEach(partition ->
                assertThat(partition).as("in the request's order").isSortedAccordingTo(Comparator.comparingInt(r -> order.indexOf(r.key()))));
        for (var record : records) {
            assertThat(Contract.faults("loan", record.value())).isEmpty();
            var loan = Contract.JSON.readTree(record.value());
            assertThat(loan.required("titleId").asString()).isEqualTo(record.key());
            var receivedAt = Instant.parse(loan.required("receivedAt").asString());
            assertThat(receivedAt).isBetween(before.minusMillis(1), acceptedAt);
            assertThat(Instant.ofEpochMilli(record.timestamp())).as("the time of sending").isBetween(before.minusMillis(1), after);
        }
        assertThat(records.stream().map(r -> Contract.JSON.readTree(r.value()).required("receivedAt").asString()).distinct()).hasSize(1);
    }

    @Test
    void theHeaders() {
        var titles = App.titles(3);
        assertThat(app.handIn("desk-01", key, titles).status()).isEqualTo(202);
        var records = recorded("desk-01");
        assertThat(records).hasSize(3).allSatisfy(record -> {
            var headers = Contract.JSON.createObjectNode();
            record.headers().forEach(header -> headers.put(header.key(), Kafka.header(record, header.key())));
            assertThat(Contract.faults("loan-headers", headers.toString())).isEmpty();
            assertThat(record.headers().headers("first")).hasSize(record.key().equals(titles[0]) ? 1 : 0);
        });
        assertThat(records.stream().map(r -> Kafka.header(r, "copy")).distinct()).hasSize(1);
    }

    /** loan-counter puts the opening figures onto the shards by the same rule. */
    @Test
    void theProducersOwnChoiceOfPartition() {
        var titles = Contract.vectors("shards").required("titles").valueStream().toList();
        app.handIn("desk-01", key, titles.stream().map(t -> t.required("titleId").asString()).toArray(String[]::new));
        var partitions = recorded("desk-01").stream().collect(Collectors.toMap(ConsumerRecord::key, ConsumerRecord::partition));
        assertThat(partitions).hasSize(titles.size());
        for (var title : titles) {
            assertThat(partitions).containsEntry(title.required("titleId").asString(), title.required("partition").asInt());
        }
    }

    /** The time goes on in UTC and cut, while the request is known by it as it was sent. */
    @Test
    void theTimeAsItWasSentAndAsItGoesOn() {
        var title = App.titles(1)[0];
        var lentAt = Instant.now().minusSeconds(60).toString().substring(0, 19);
        var sent = lentAt + ".123999Z";
        assertThat(app.post(pass("desk-01"), key, "{\"loans\":[" + App.loan(title, sent) + "]}").status()).isEqualTo(202);
        var record = recorded("desk-01").getFirst();
        assertThat(Contract.JSON.readTree(record.value()).required("loanedAt").asString()).isEqualTo(lentAt + ".123Z");
        assertThat(Kafka.header(record, "request-key")).isEqualTo(RequestKey.of("desk-01", key, List.of(new Loans.Loan(title, sent))));
    }

    /** The sending half of "once": every repeat is written whole again, under the same key and as a copy of its own. */
    @Test
    void theSameRequestTenTimesAtOnce() {
        var titles = App.titles(8);
        var body = App.loans(titles);
        var replies = Together.run(10, n -> app.post(pass("desk-01"), key, body));
        assertThat(replies).extracting(Reply::status).containsOnly(202);
        var records = recorded("desk-01");
        assertThat(records).hasSize(80);
        assertThat(records.stream().map(r -> Kafka.header(r, "request-key")).distinct()).hasSize(1);
        var copies = records.stream().collect(Collectors.groupingBy(r -> Kafka.header(r, "copy")));
        assertThat(copies).hasSize(10);
        assertThat(copies.values()).allSatisfy(copy -> {
            assertThat(copy).extracting(ConsumerRecord::key).containsExactlyInAnyOrder(titles);
            assertThat(copy.stream().filter(r -> Kafka.header(r, "first") != null)).hasSize(1);
        });
    }

    /** Another desk's same key, and the same key with other loans, are other requests. */
    @Test
    void whatElseMakesAnotherRequest() {
        var body = App.loans(App.titles(2));
        app.post(pass("desk-01"), key, body);
        app.post(pass("desk-02"), key, body);
        app.handIn("desk-01", key, App.titles(2));
        assertThat(recorded("desk-01").stream().map(r -> Kafka.header(r, "request-key")).distinct()).hasSize(2);
        assertThat(recorded("desk-02").stream().map(r -> Kafka.header(r, "request-key")).distinct()).hasSize(1);
    }

    /** A 400 is never sent again, so good loans mustn't get one for a header that says nothing about them. */
    @ParameterizedTest
    @ValueSource(strings = {"text/html", "garbage", "application/xml, text/*;q=0.5", "application/json;q=0", "*/*;q=x", ""})
    void theAnswerIsJsonWhateverAcceptSays(String accept) {
        var good = app.send(request(accept, App.loans(App.titles(1))));
        assertThat(good.status()).as(good.text()).isEqualTo(202);
        assertThat(good.headers().firstValue("Content-Type")).hasValue("application/json");
        assertThat(good.body().required("accepted").asInt()).isEqualTo(1);
        assertThat(recorded("desk-01")).hasSize(1);

        var old = app.send(request(accept, "{\"loans\":[" + App.loan("a", "2020-01-01T00:00:00Z") + "]}"));
        assertThat(old.status()).isEqualTo(422);
        assertThat(old.code()).isEqualTo("too-old");
        assertThat(old.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(app.send(request(accept, "{")).code()).isEqualTo("invalid-request");
    }

    private HttpRequest.Builder request(String accept, String body) {
        return app.request("/v1/loans").header("Authorization", "Bearer " + pass("desk-01")).header("Idempotency-Key", key)
                .header("Content-Type", "application/json").header("Accept", accept).POST(HttpRequest.BodyPublishers.ofString(body));
    }

    /** All or none. */
    @Test
    void aRequestThatIsRefusedLeavesNothing() {
        var title = App.titles(1)[0];
        var good = App.loan(title, Instant.now().toString());
        var old = App.loan(title, Instant.now().minusSeconds(8 * 24 * 3600).toString());
        var ahead = App.loan(title, Instant.now().plusSeconds(300).toString());
        var tooOld = app.post(pass("desk-01"), key, "{\"loans\":[" + good + "," + ahead + "," + old + "," + good + "]}");
        assertThat(tooOld.status()).isEqualTo(422);
        assertThat(tooOld.code()).isEqualTo("clock-ahead");
        assertThat(tooOld.body().required("refused").valueStream().map(JsonNode::asInt)).containsExactly(1, 2);
        var yearZero = app.post(pass("desk-01"), key, "{\"loans\":[" + App.loan(title, "0000-01-01T00:00:00Z") + "]}");
        assertThat(yearZero.body()).isEqualTo(((ObjectNode) Contract.JSON.readTree(Contract.example("too-old")))
                .set("refused", Contract.JSON.createArrayNode().add(0)));
        assertThat(recorded("desk-01")).isEmpty();
    }

    private List<ConsumerRecord<String, String>> recorded(String desk) {
        return Kafka.shared().committed("loans").stream()
                .filter(record -> Kafka.header(record, "request-key").startsWith(desk + ":" + key + ":")).toList();
    }

    private static String pass(String desk) {
        return Passes.of(desk);
    }
}
