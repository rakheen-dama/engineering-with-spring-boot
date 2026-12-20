package com.engineeringwithspringboot.newsfeed.systemtests.support;

import java.util.List;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** The queues, as an operator sees them: how much is waiting, and a message sent by hand. */
public final class Queue {

    private static final SqsClient SQS = SqsClient.builder().endpointOverride(Infra.sqs()).region(Region.EU_WEST_1)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("tests", "tests"))).build();

    private Queue() {
    }

    public static void send(String queue, String body) {
        var url = url(queue);
        SQS.sendMessage(b -> b.queueUrl(url).messageBody(body));
    }

    /** Messages waiting, and messages a worker has. */
    static int messages(String queue) {
        var url = url(queue);
        var counts = List.of(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE);
        return SQS.getQueueAttributes(b -> b.queueUrl(url).attributeNames(counts)).attributes().values().stream()
                .mapToInt(Integer::parseInt).sum();
    }

    private static String url(String queue) {
        return SQS.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    }
}
