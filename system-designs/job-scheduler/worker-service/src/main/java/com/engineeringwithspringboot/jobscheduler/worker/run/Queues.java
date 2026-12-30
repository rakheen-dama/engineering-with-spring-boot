package com.engineeringwithspringboot.jobscheduler.worker.run;

import com.engineeringwithspringboot.jobscheduler.worker.WorkerProperties;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * worker-service reads the queues of runs, so it makes them. A run that has been received as often as it may be and
 * isn't deleted goes to the dead-letter queue, which schedule-service reads.
 */
@Component
class Queues {

    final String fast;
    final String slow;

    Queues(SqsClient sqs, WorkerProperties properties) {
        var names = properties.names();
        var dead = sqs.createQueue(b -> b.queueName(names.dead())).queueUrl();
        var arn = sqs.getQueueAttributes(b -> b.queueUrl(dead).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
        var attributes = Map.of(
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(properties.visibilityTimeout().toSeconds()),
                QueueAttributeName.REDRIVE_POLICY, "{\"deadLetterTargetArn\":\"" + arn + "\",\"maxReceiveCount\":"
                        + properties.attempts() + "}");
        this.fast = sqs.createQueue(b -> b.queueName(names.fast()).attributes(attributes)).queueUrl();
        this.slow = sqs.createQueue(b -> b.queueName(names.slow()).attributes(attributes)).queueUrl();
    }
}
