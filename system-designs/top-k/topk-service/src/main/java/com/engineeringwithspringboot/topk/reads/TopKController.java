package com.engineeringwithspringboot.topk.reads;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/views/top-k?window=hour|day|month|all-time|rolling-hour&k=1..1000}. */
@RestController
class TopKController {

    static final int MAX_K = 1000;

    private final Reads reads;
    private final CounterClient counter;
    private final AtomicLong served = new AtomicLong();

    TopKController(Reads reads, CounterClient counter) {
        this.reads = reads;
        this.counter = counter;
    }

    @GetMapping("/v1/views/top-k")
    TopK topK(@RequestParam String window, @RequestParam(defaultValue = "10") int k) {
        var w = Window.of(window).orElseThrow(() -> new IllegalArgumentException(
                "window must be hour, day, month, all-time or rolling-hour"));
        if (k < 1 || k > MAX_K) {
            throw new IllegalArgumentException("k must be 1-" + MAX_K);
        }
        var top = reads.read(w, k);
        served.incrementAndGet();
        return top;
    }

    /** Reads served, and how many of them called counter-service. */
    @GetMapping("/internal/stats")
    Map<String, Long> stats() {
        return Map.of("served", served.get(), "counterCalls", counter.calls());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(Reads.Unavailable.class)
    ProblemDetail unavailable(Reads.Unavailable e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }
}
