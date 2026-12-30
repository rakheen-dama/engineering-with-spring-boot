package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Leaves the message where it is and changes when it shows up again. It stays the same message, so SQS's receive count
 * is the number of attempts, whether they ended with an error or with a dead worker. After the last one SQS itself moves
 * it to the dead-letter queue, and schedule-service marks the run as FAILED.
 */
@Component
@ConditionalOnProperty(name = "worker.retry", havingValue = "visibility")
class RetryByVisibility implements Retries {

    private final Outcomes outcomes;
    private final WorkerProperties properties;

    RetryByVisibility(Outcomes outcomes, WorkerProperties properties) {
        this.outcomes = outcomes;
        this.properties = properties;
    }

    @Override
    public void failed(Received received, Exception error) {
        outcomes.report(received, Outcomes.Status.RETRYING, error);
        boolean last = received.attempt() >= properties.attempts();
        received.hideFor(last ? Duration.ZERO : properties.backoff().get(received.attempt() - 1));
    }
}
