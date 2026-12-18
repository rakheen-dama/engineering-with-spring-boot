package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.PollLog;
import java.util.List;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every 5 s, in every instance: brings to Postgres what it hasn't got yet. A position leaves the unsaved ones only after
 * Postgres was asked what it has, so a process that dies in between, or a report that comes in between, costs nothing but
 * the same work again. Each is written at most once a round, however many reports it got.
 */
@Component
class Flusher {

    static final int BATCH = 500;

    private final LivePositions live;
    private final PositionTable table;
    private final RedisGate gate;
    private final PollLog log = new PollLog(LoggerFactory.getLogger(Flusher.class), "saving positions");

    Flusher(LivePositions live, PositionTable table, RedisGate gate) {
        this.live = live;
        this.table = table;
        this.gate = gate;
    }

    @Scheduled(fixedDelay = 5_000)
    void flush() {
        if (!gate.isOpen()) {
            return;
        }
        log.poll(() -> {
            try {
                long started = live.now();
                List<Place> batch;
                while (!(batch = live.unsavedBefore(started, BATCH)).isEmpty()) {
                    save(batch);
                }
            } catch (RedisGate.Away e) {
                // the gate has said so in the log; what is unsaved stays so
            }
        });
    }

    void save(List<Place> batch) {
        var positions = live.find(batch);
        if (!positions.isEmpty()) {
            table.save(positions);
        }
        live.settle(batch, table.find(batch));
    }
}
