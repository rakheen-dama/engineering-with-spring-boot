package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;

/**
 * An outage of what this service needs: one line in the log when it begins, one when it is over, however many notice and however
 * often. What is broken is asked and not read from the error: whoever fails has got no further than the first shard that doesn't
 * answer. Nobody waits for the asking or the log.
 */
public final class OutageLog {

    private static final Logger log = LoggerFactory.getLogger(OutageLog.class);

    private final Supplier<Map<String, Throwable>> unanswered;
    private final ExecutorService inOrder = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("outages").factory());
    private final Set<String> waiting = new HashSet<>();
    /** What has been said of this outage. That thread's alone. */
    private final Set<String> said = new HashSet<>();

    /** @param unanswered asks everything that is needed: what doesn't answer, and why */
    public OutageLog(Supplier<Map<String, Throwable>> unanswered) {
        this.unanswered = unanswered;
    }

    /** @param who what can't go on, such as "counting" */
    public synchronized void failed(String who, Throwable why) {
        if (waiting.add(who)) {
            inOrder.execute(() -> begun(who, why));
        }
    }

    public synchronized void goesOn(String who) {
        if (waiting.remove(who) && waiting.isEmpty()) {
            inOrder.execute(this::over);
        }
    }

    private void begun(String who, Throwable why) {
        var away = new LinkedHashMap<>(unanswered.get());
        if (away.isEmpty() && said.isEmpty()) {
            log.warn("{} waits, though every shard and Kafka answer ({})", who, innermost(why));
            said.add(who);
        }
        away.keySet().removeAll(said);                             // whoever notices later has mostly nothing to add
        if (!away.isEmpty()) {
            log.warn("counting and publishing wait: {}", away.entrySet().stream()
                    .map(one -> one.getKey() + " isn't answering (" + innermost(one.getValue()) + ")").collect(Collectors.joining(", ")));
            said.addAll(away.keySet());
        }
    }

    private void over() {
        log.info("counting and publishing go on");
        said.clear();
    }

    private static String innermost(Throwable why) {
        var cause = NestedExceptionUtils.getMostSpecificCause(why);
        return cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
    }
}
