package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Unreadable;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads a record of {@code loans}: contracts/events/loan.schema.json and loan-headers.schema.json. */
@Component
class LoanRecords {

    private static final Pattern REQUEST_KEY = Pattern.compile("[a-z0-9][a-z0-9-]{0,31}:[A-Za-z0-9_.:-]{1,64}:[0-9a-f]{32}");
    private static final Pattern COPY = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern FIRST = Pattern.compile("1");
    private static final Pattern TITLE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}");
    private static final Pattern TIME = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");
    private static final Duration OLDEST = Duration.ofDays(7);
    private static final Duration AHEAD = Duration.ofMinutes(1);

    /** What a record turns out to be. */
    sealed interface Read {
    }

    /** @param first whether it is the request's first loan */
    record Readable(String requestKey, String copy, boolean first, Loan loan) implements Read {
    }

    record NotReadable(Unreadable record) implements Read {
    }

    private final JsonMapper json;

    LoanRecords(JsonMapper json) {
        this.json = json;
    }

    Read read(ConsumerRecord<String, String> record) {
        var key = header(record, "request-key", REQUEST_KEY);
        var copy = header(record, "copy", COPY);
        var first = header(record, "first", FIRST);
        var body = body(record.value());
        var title = text(body, "titleId", TITLE);
        var loanedAt = time(body, "loanedAt");
        var receivedAt = time(body, "receivedAt");
        boolean firstIsRight = first != null || record.headers().lastHeader("first") == null;
        if (key != null && copy != null && firstIsRight && title != null && loanedAt != null && receivedAt != null) {
            return new Readable(key, copy, first != null, new Loan(title, loanedAt, receivedAt));
        }
        var sent = Instant.ofEpochMilli(record.timestamp());
        return new NotReadable(new Unreadable(record.partition(), record.offset(), key, copy,
                loanedAt == null ? sent.minus(OLDEST) : loanedAt, loanedAt == null ? sent.plus(AHEAD) : loanedAt.plusMillis(1)));
    }

    private JsonNode body(String value) {
        try {
            return json.readTree(value == null ? "" : value);
        } catch (JacksonException e) {
            return json.missingNode();
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name, Pattern pattern) {
        var header = record.headers().lastHeader(name);
        return header == null || header.value() == null ? null : matching(new String(header.value(), StandardCharsets.UTF_8), pattern);
    }

    private static String text(JsonNode body, String field, Pattern pattern) {
        var value = body.path(field);
        return value.isString() ? matching(value.asString(), pattern) : null;
    }

    private static Instant time(JsonNode body, String field) {
        try {
            var text = text(body, field, TIME);
            return text == null ? null : Instant.parse(text);
        } catch (DateTimeException e) {
            return null;                                                    // 30 February
        }
    }

    private static String matching(String text, Pattern pattern) {
        return pattern.matcher(text).matches() ? text : null;
    }
}
