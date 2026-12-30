package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Sends the run again, with a delay, and counts the attempts by the message's receive count. But this is a new
 * message, and its count begins at one: no delay ever grows, and nobody ever gives up.
 */
@Component
@ConditionalOnProperty(name = "worker.retry", havingValue = "re-send")
class RetryByReSending implements Retries {

    private final Outcomes outcomes;
    private final WorkerProperties properties;

    RetryByReSending(Outcomes outcomes, WorkerProperties properties) {
        this.outcomes = outcomes;
        this.properties = properties;
    }

    @Override
    public void failed(Received received, Exception error) {
        if (received.attempt() >= properties.attempts()) {
            outcomes.report(received, Outcomes.Status.FAILED, error);
        } else {
            outcomes.report(received, Outcomes.Status.RETRYING, error);
            var delay = properties.backoff().get(received.attempt() - 1);
            received.sqs().sendMessage(b -> b.queueUrl(received.queueUrl()).messageBody(received.message().body())
                    .messageAttributes(received.message().messageAttributes()).delaySeconds((int) delay.toSeconds()));
        }
        received.delete();
    }
}
