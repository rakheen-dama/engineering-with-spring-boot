package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

import com.engineeringwithspringboot.showcase.topk.loaningest.IngestProperties;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a request to Kafka in one transaction: whole or not at all (contracts/events.md). It returns once the commit has. Until
 * then nobody can tell, and the desk sends the request again with its key.
 *
 * <p>Within 4 s, whatever Kafka does: {@code ingest.send-timeout} (2 s) to get a producer and to send, a second more for a send
 * that began in time, another for the commit ({@code max.block.ms}).
 */
@Component
public class Recorder {

    private final Producers producers;
    private final Broker broker;
    private final IngestProperties properties;
    private final JsonMapper json;
    private final Tracer tracer;

    Recorder(Producers producers, Broker broker, IngestProperties properties, JsonMapper json, Tracer tracer) {
        this.producers = producers;
        this.broker = broker;
        this.properties = properties;
        this.json = json;
        this.tracer = tracer;
    }

    public void record(String requestKey, List<LoanEvent> loans) {
        var records = records(requestKey, loans);
        long deadline = System.nanoTime() + properties.sendTimeout().toNanos();
        var named = producers.take(properties.producerWait());
        boolean committed = false;
        try {
            send(named.producer(), records, deadline);
            named.producer().commitTransaction();
            committed = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refused(Code.NOT_RECORDED, e);
        } catch (RuntimeException | ExecutionException | TimeoutException e) {
            broker.inDoubt(e);
            throw new Refused(Code.NOT_RECORDED, e);
        } finally {
            if (committed) {
                producers.giveBack(named);
            } else {
                producers.broken(named);
            }
        }
    }

    private static void send(Producer<String, String> producer, List<ProducerRecord<String, String>> records, long deadline)
            throws InterruptedException, ExecutionException, TimeoutException {
        producer.beginTransaction();
        var sent = new ArrayList<Future<?>>(records.size());
        for (var record : records) {
            if (System.nanoTime() >= deadline) {
                throw new TimeoutException("not sent in time");
            }
            sent.add(producer.send(record));
        }
        for (var one : sent) {
            one.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        }
    }

    private List<ProducerRecord<String, String>> records(String requestKey, List<LoanEvent> loans) {
        var copy = UUID.randomUUID().toString();
        var trace = traceparent();
        var records = new ArrayList<ProducerRecord<String, String>>(loans.size());
        for (var loan : loans) {
            var headers = new RecordHeaders();
            headers.add("request-key", utf8(requestKey));
            headers.add("copy", utf8(copy));
            if (records.isEmpty()) {
                headers.add("first", utf8("1"));                       // so that a repeat counts as one, not once per shard
            }
            if (trace != null) {
                headers.add("traceparent", utf8(trace));
            }
            records.add(new ProducerRecord<>(properties.topics().loans(), null, loan.titleId(), json.writeValueAsString(loan), headers));
        }
        return records;
    }

    /** The request's own trace (W3C Trace Context), or null if there is none. */
    private String traceparent() {
        var span = tracer.currentSpan();
        if (span == null || span.context().traceId().isEmpty()) {
            return null;
        }
        return "00-" + span.context().traceId() + "-" + span.context().spanId()
                + (Boolean.TRUE.equals(span.context().sampled()) ? "-01" : "-00");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
