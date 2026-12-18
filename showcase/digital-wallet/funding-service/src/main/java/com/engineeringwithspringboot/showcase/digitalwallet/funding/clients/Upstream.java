package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * What came of a call to another service: its answer, a {@link ClearNo} (only the codes it promises to mean that), or
 * {@link NoAnswer}. The log gets one line when the service stops answering and one when it is back.
 */
final class Upstream {

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Problem(String code, Long balance) {
    }

    private final Logger log;
    private final String name;
    private final Set<String> refusals;
    private final AtomicBoolean away = new AtomicBoolean();

    Upstream(Logger log, String name, Set<String> refusals) {
        this.log = log;
        this.name = name;
        this.refusals = refusals;
    }

    <T> T ask(Supplier<T> call) {
        T answer;
        try {
            answer = call.get();
        } catch (RestClientResponseException e) {
            var problem = problem(e);
            if (e.getStatusCode().is4xxClientError() && problem.code() != null && refusals.contains(problem.code())) {
                reached();
                throw new ClearNo(name, problem.code(), problem.balance());
            }
            throw silent("answered " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw silent("didn't answer (" + e.getMostSpecificCause().getClass().getSimpleName() + ")");
        }
        if (answer == null) {
            throw silent("answered with something unusable");
        }
        reached();
        return answer;
    }

    /** A second try for what can't happen twice. */
    <T> T askTwice(Supplier<T> call) {
        try {
            return ask(call);
        } catch (NoAnswer e) {
            return ask(call);
        }
    }

    private static Problem problem(RestClientResponseException e) {
        try {
            var problem = e.getResponseBodyAs(Problem.class);
            return problem == null ? new Problem(null, null) : problem;
        } catch (RuntimeException unreadable) {
            return new Problem(null, null);
        }
    }

    private void reached() {
        if (away.compareAndSet(true, false)) {
            log.info("{} answers again", name);
        }
    }

    private NoAnswer silent(String what) {
        var message = name + " " + what;
        if (away.compareAndSet(false, true)) {
            log.warn("{}; trying on quietly", message);
        }
        return new NoAnswer(message);
    }
}
