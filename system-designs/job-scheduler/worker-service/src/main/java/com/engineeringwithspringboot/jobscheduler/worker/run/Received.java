package com.engineeringwithspringboot.jobscheduler.worker.run;

import java.time.Duration;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/** A message a worker has in its hands: hidden from the others for a while, not gone. */
public record Received(SqsClient sqs, String queueUrl, Message message, RunMessage run, int attempt) {

    void delete() {
        sqs.deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle()));
    }

    /** From now on, for so long. Zero: anybody may have it. */
    void hideFor(Duration time) {
        sqs.changeMessageVisibility(b -> b.queueUrl(queueUrl).receiptHandle(message.receiptHandle())
                .visibilityTimeout((int) time.toSeconds()));
    }

    String traceparent() {
        var attribute = message.messageAttributes().get("traceparent");
        return attribute == null ? null : attribute.stringValue();
    }
}
