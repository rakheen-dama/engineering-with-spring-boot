package com.engineeringwithspringboot.apidesign.inventory;

import com.engineeringwithspringboot.apidesign.support.ByteProxy;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 4's harness: each checker makes {@code warmup} calls, then {@code calls} timed ones, one at a time.
 * Reports wire bytes per call and latency percentiles. Timings go in the README with the hardware; tests only
 * check that it runs and that the byte counts come out in the expected order.
 */
final class InternalCallBenchmark {

    record Result(String strategy, long bytesPerCall, double p50Micros, double p99Micros) {
    }

    static Map<String, Result> run(Map<String, SeatChecker> checkers, ByteProxy http, ByteProxy grpc, long event,
                                   List<Long> seats, int warmup, int calls) {
        var results = new LinkedHashMap<String, Result>();
        for (var name : List.of("rest-json", "grpc")) {
            var checker = checkers.get(name);
            for (int i = 0; i < warmup; i++) checker.check(event, seats);
            http.reset();
            grpc.reset();
            var nanos = new long[calls];
            for (int i = 0; i < calls; i++) {
                long start = System.nanoTime();
                checker.check(event, seats);
                nanos[i] = System.nanoTime() - start;
            }
            Arrays.sort(nanos);
            results.put(name, new Result(name, (http.bytes() + grpc.bytes()) / calls,
                    nanos[calls / 2] / 1_000.0, nanos[(int) Math.ceil(calls * 0.99) - 1] / 1_000.0));
        }
        return results;
    }

    /** The JSON reply's size if it were gzipped: what HTTP compression would save rest-json, for the README. */
    static int gzippedJsonReply(Map<Long, Boolean> reply) {
        var seats = reply.entrySet().stream().map(e -> Map.of("ticketId", e.getKey(), "available", e.getValue())).toList();
        var json = JsonMapper.builder().build().writeValueAsBytes(Map.of("seats", seats));
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) {
            gzip.write(json);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out.size();
    }

    private InternalCallBenchmark() {
    }
}
