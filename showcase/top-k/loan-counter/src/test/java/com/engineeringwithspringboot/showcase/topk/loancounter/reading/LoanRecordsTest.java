package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Unreadable;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoanRecords.NotReadable;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoanRecords.Readable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** What is a loan, and what is set aside as unreadable. */
class LoanRecordsTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String KEY = "desk-01:7f0c2f5e-3f0a-4f5e-9f0b-0d6c5f1f2a01:609cb7d41e5d7352934fc61b26cacb2b";
    private static final String COPY = "3b1c5d7e-0a2b-4c3d-8e4f-5a6b7c8d9e0f";
    private static final Instant SENT = Instant.parse("2026-12-30T14:00:00.030Z");

    private final LoanRecords records = new LoanRecords(JSON);

    private static ConsumerRecord<String, String> record(String value, Map<String, String> headers) {
        var all = new RecordHeaders();
        headers.forEach((name, text) -> all.add(name, text.getBytes(StandardCharsets.UTF_8)));
        return new ConsumerRecord<>("loans", 2, 17, SENT.toEpochMilli(), TimestampType.CREATE_TIME, 0, 0, "hw-0007", value, all, Optional.empty());
    }

    private static String example(String name) throws IOException {
        return Files.readString(Path.of("../contracts/examples/" + name + ".json"));
    }

    @Test
    void theContractsExample() throws IOException {
        var headers = new HashMap<String, String>();
        JSON.readTree(example("loan-headers")).properties().forEach(header -> headers.put(header.getKey(), header.getValue().asString()));
        var loan = new Loan("hw-0007", Instant.parse("2026-12-30T13:58:20Z"), Instant.parse("2026-12-30T14:00:00.021Z"));
        assertThat(records.read(record(example("loan-event"), headers))).isEqualTo(new Readable(KEY, COPY, true, loan));
        headers.remove("first");
        headers.remove("traceparent");
        assertThat(records.read(record(example("loan-event"), headers))).isEqualTo(new Readable(KEY, COPY, false, loan));
        assertThat(records.read(record(example("loan-event").replace("{", "{\"later\": [1], "), headers)))
                .as("a field we don't know").isEqualTo(new Readable(KEY, COPY, false, loan));
    }

    /** What the record says about itself is kept if it is as it should be, and nothing else of it. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "no JSON                   | x  | x  | - | not json",
            "nothing                   | x  | x  | - | ",
            "a list                    | x  | x  | - | []",
            "no title                  | x  | x  | - | {'loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "a title that is a number  | x  | x  | - | {'titleId':12,'loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "a title with a NUL        | x  | x  | - | {'titleId':'a\\u0000','loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "a day that isn't          | x  | x  | - | {'titleId':'a','loanedAt':'2026-02-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "a time without its zone   | x  | x  | - | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "never received            | x  | x  | - | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000Z'}",
            "no key                    | -  | x  | - | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "another kind of key       | k  | x  | - | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "no copy                   | x  | -  | - | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}",
            "a first that isn't 1      | x  | x  | 0 | {'titleId':'a','loanedAt':'2026-12-30T13:58:20.000Z','receivedAt':'2026-12-30T14:00:00.021Z'}"})
    void unreadable(String name, String key, String copy, String first, String value) {
        var headers = new HashMap<String, String>();
        if (!key.equals("-")) {
            headers.put("request-key", key.equals("x") ? KEY : key);
        }
        if (!copy.equals("-")) {
            headers.put("copy", COPY);
        }
        if (!first.equals("-")) {
            headers.put("first", first);
        }
        boolean dated = value != null && value.contains("13:58:20.000Z") && !value.contains("02-30");
        assertThat(records.read(record(value == null ? null : value.replace('\'', '"'), headers))).isEqualTo(new NotReadable(new Unreadable(2, 17,
                key.equals("x") ? KEY : null, copy.equals("x") ? COPY : null,
                dated ? Instant.parse("2026-12-30T13:58:20Z") : Instant.parse("2026-12-23T14:00:00.030Z"),
                dated ? Instant.parse("2026-12-30T13:58:20.001Z") : Instant.parse("2026-12-30T14:01:00.030Z"))));
    }
}
