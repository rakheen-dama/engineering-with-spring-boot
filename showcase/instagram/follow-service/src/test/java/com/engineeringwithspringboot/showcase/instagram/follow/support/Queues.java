package com.engineeringwithspringboot.showcase.instagram.follow.support;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;

/** Compose's SQS, one for all tests; each uses queues of its own. */
public final class Queues {

    private static final int PORT = Containers.freePort();
    private static final GenericContainer<?> SERVER = new GenericContainer<>("softwaremill/elasticmq-native:1.7.1")
            .withExposedPorts(9324).withCreateContainerCmdModifier(Containers.limits(128, PORT, 9324))
            .waitingFor(Wait.forListeningPorts(9324));
    private static final SqsClient SQS;

    static {
        SERVER.start();
        SQS = SqsClient.builder().endpointOverride(URI.create(url())).region(Region.EU_WEST_1).credentialsProvider(Dynamo.key("test")).build();
    }

    private Queues() {
    }

    public static String url() {
        return "http://127.0.0.1:" + PORT;
    }

    public static SqsClient sqs() {
        return SQS;
    }

    public static String create(String queue) {
        return SQS.createQueue(b -> b.queueName(queue)).queueUrl();
    }

    /** Takes what is in the queue this moment. */
    public static List<Message> take(String queueUrl) {
        var all = new ArrayList<Message>();
        while (true) {
            var some = SQS.receiveMessage(b -> b.queueUrl(queueUrl).maxNumberOfMessages(10).messageAttributeNames("All").visibilityTimeout(600)
                    .waitTimeSeconds(0)).messages();
            if (some.isEmpty()) {
                return all;
            }
            some.forEach(m -> SQS.deleteMessage(b -> b.queueUrl(queueUrl).receiptHandle(m.receiptHandle())));
            all.addAll(some);
        }
    }

    /** It stands still, and goes on whatever the test does. */
    public static void whilePaused(Runnable test) {
        Containers.pause(SERVER);
        try {
            test.run();
        } finally {
            Containers.goOn(SERVER);
        }
    }
}
