package com.engineeringwithspringboot.showcase.digitalwallet.notification.movements;

import com.engineeringwithspringboot.showcase.digitalwallet.notification.movements.Movement.Unreadable;
import com.engineeringwithspringboot.showcase.digitalwallet.notification.support.DatabaseErrors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.listener.RetryListener;
import org.springframework.stereotype.Component;

/**
 * What the log says when an event can't be stored: one line when the database goes and one when it is back, one for each
 * event that is set aside, with its place in the topic and never with what is in it.
 */
@Component
class Trouble implements RetryListener {

    private static final Logger log = LoggerFactory.getLogger(Trouble.class);
    private static final int EVERY = 60;                     // tries, a second apart

    private final AtomicBoolean databaseAway = new AtomicBoolean();
    private final AtomicBoolean cannotSetAside = new AtomicBoolean();

    /** An event was stored. */
    void over() {
        if (databaseAway.compareAndSet(true, false)) {
            log.info("movements: the database is back");
        }
    }

    @Override
    public void failedDelivery(ConsumerRecord<?, ?> record, Exception e, int attempt) {
        if (DatabaseErrors.unavailable(e) || DatabaseErrors.tooSlow(e)) {
            if (databaseAway.compareAndSet(false, true)) {
                log.warn("movements: the database is unavailable; trying on quietly, nothing is passed over ({})", reason(e));
            }
        } else if (!ListenerConfig.never(e) && attempt % EVERY == 1) {
            log.error("{}-{} offset {} can't be stored, try {}; its partition waits", record.topic(), record.partition(),
                    record.offset(), attempt, e);
        }
    }

    @Override
    public void recovered(ConsumerRecord<?, ?> record, Exception e) {
        cannotSetAside.set(false);
        log.error("set aside in the dead-letter topic, somebody isn't told: {}-{} offset {}: {}", record.topic(),
                record.partition(), record.offset(), reason(e));
    }

    @Override
    public void recoveryFailed(ConsumerRecord<?, ?> record, Exception original, Exception failure) {
        if (cannotSetAside.compareAndSet(false, true)) {
            log.warn("{}-{} offset {} can't be read, and the dead-letter topic can't be written; trying on quietly ({})",
                    record.topic(), record.partition(), record.offset(), failure.getClass().getSimpleName());
        }
    }

    /** A database's message can quote the row, so only its kind is named. */
    static String reason(Exception e) {
        var cause = NestedExceptionUtils.getMostSpecificCause(e);
        return cause instanceof Unreadable ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
