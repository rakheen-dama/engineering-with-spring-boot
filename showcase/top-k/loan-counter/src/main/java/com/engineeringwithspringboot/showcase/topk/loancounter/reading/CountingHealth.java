package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Readiness' {@code counting} (contracts/counting.md, "Connections"): all shards answer, Kafka answers, and the reading thread
 * has been round lately. Asked all at once, since whoever asks waits 1 s at most.
 */
@Component("countingHealthIndicator")
class CountingHealth implements HealthIndicator, DisposableBean {

    private static final long PATIENCE = 800;

    private final Shards shards;
    private final LoansTopic topic;
    private final Reader reader;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    CountingHealth(Shards shards, LoansTopic topic, Reader reader) {
        this.shards = shards;
        this.topic = topic;
        this.reader = reader;
    }

    @Override
    public Health health() {
        var complaints = new ArrayList<>(reader.complaints());
        if (shards.refusal() != null) {
            complaints.add(shards.refusal());
        }
        var asked = new ArrayList<Callable<String>>();
        asked.add(() -> topic.describe().id());
        try {
            shards.all().stream().<Callable<String>>map(shard -> () -> answers(shard)).forEach(asked::add);
        } catch (RuntimeException e) {
            complaints.add(e.getMessage());
        }
        complaints.addAll(unanswered(asked));
        return complaints.isEmpty() ? Health.up().build() : Health.down().withDetail("because", complaints).build();
    }

    private static String answers(Shard shard) {
        return shard.db().sql("SELECT 'yes'").query(String.class).single();
    }

    private List<String> unanswered(List<Callable<String>> asked) {
        var complaints = new ArrayList<String>();
        try {
            var answers = threads.invokeAll(asked, PATIENCE, TimeUnit.MILLISECONDS);
            for (int i = 0; i < answers.size(); i++) {
                if (answers.get(i).state() != java.util.concurrent.Future.State.SUCCESS) {
                    complaints.add((i == 0 ? "Kafka" : "shard " + (i - 1)) + " doesn't answer");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            complaints.add("interrupted");
        }
        return complaints;
    }

    @Override
    public void destroy() {
        threads.shutdown();
    }
}
