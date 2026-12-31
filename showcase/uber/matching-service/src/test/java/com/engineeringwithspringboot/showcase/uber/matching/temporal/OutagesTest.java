package com.engineeringwithspringboot.showcase.uber.matching.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.Candidate;
import com.engineeringwithspringboot.showcase.uber.matching.search.Found;
import com.engineeringwithspringboot.showcase.uber.matching.search.FoundBy;
import com.engineeringwithspringboot.showcase.uber.matching.search.Ids;
import com.engineeringwithspringboot.showcase.uber.matching.search.MatchWorkflow;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import com.engineeringwithspringboot.showcase.uber.matching.search.Rider;
import com.engineeringwithspringboot.showcase.uber.matching.search.Rules;
import com.engineeringwithspringboot.showcase.uber.matching.search.SearchSteps;
import com.engineeringwithspringboot.showcase.uber.matching.support.Line;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowStub;
import io.temporal.opentracing.OpenTracingOptions;
import io.temporal.testserver.TestServer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

/** Temporal goes and comes back ten times in a row: nothing is run twice, and nothing piles up. */
class OutagesTest {

    private static final Duration LONG = Duration.ofMinutes(5);

    private final Map<UUID, Integer> looks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> offers = new ConcurrentHashMap<>();
    private final RideRequest open = new RideRequest(UUID.randomUUID(), 0, 0, Instant.now().plus(LONG));

    @Test
    void tenInARow() throws Exception {
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        var server = TestServer.createPortBoundServer(port, true);
        var line = new Line(port);
        var nobody = new MatchingProperties.Peer(URI.create("http://127.0.0.1:1"), "a-token-of-a-good-length");
        var properties = new MatchingProperties(null, new MatchingProperties.Temporal("127.0.0.1:" + line.port(), "default", "matching"),
                new Rules(Duration.ofSeconds(2), Duration.ofSeconds(1), 3_000, 10_000, 10, Duration.ofSeconds(5)), nobody, nobody, nobody);
        var tracing = OpenTracingOptions.getDefaultInstance();
        var polls = new Polls();
        var link = new TemporalLink(properties, tracing, polls);
        var searches = new Searches(link, link.client(), properties);
        var workers = new Workers(properties, new Steps(), tracing, polls);
        workers.start();
        try {
            ready(link);
            search(searches, open);                                      // its driver thinks all the time
            search(searches, ride());
            await().atMost(Duration.ofSeconds(5)).until(() -> polls.waiting() >= 10);
            int waiting = polls.waiting();
            var threads = threads();
            for (int outage = 1; outage <= 10; outage++) {
                line.cut();
                await().atMost(Duration.ofSeconds(5)).until(() -> link.health().getStatus().equals(Status.DOWN) && !polls.asking());
                Thread.sleep(500);
                line.mend();
                ready(link);
                search(searches, ride());
                await("as many ask for work as before, outage " + outage).atMost(Duration.ofSeconds(5)).until(() -> polls.waiting() == waiting);
            }
            searches.closed(open.rideId());
            var search = WorkflowStub.fromTyped(link.client().newWorkflowStub(MatchWorkflow.class, Ids.search(open.rideId())));
            await("the open one hears of its end").atMost(Duration.ofSeconds(5)).until(() -> search.describe().getStatus()
                    == WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_COMPLETED);
            assertThat(looks).hasSize(12).allSatisfy((ride, times) -> assertThat(times).isEqualTo(1));
            assertThat(offers).hasSize(12).allSatisfy((ride, times) -> assertThat(times).isEqualTo(1));
            assertThat(threads()).as("threads after ten outages").isEqualTo(threads);

            line.cut();
            await().atMost(Duration.ofSeconds(5)).until(() -> !polls.asking());
        } finally {
            var stopping = Instant.now();
            workers.stop();
            assertThat(Duration.between(stopping, Instant.now())).as("stopping while Temporal is away").isLessThan(Duration.ofSeconds(12));
            link.close();
            line.close();
            server.close();
        }
        await("nobody asks any more").atMost(Duration.ofSeconds(3)).until(() -> polls.waiting() == 0);
    }

    /** The workers' and their connections', by name. Not gRPC's shared pool, whose idle threads end by themselves after a minute. */
    private static Map<String, Long> threads() {
        return Thread.getAllStackTraces().keySet().stream().map(thread -> thread.getName().replaceAll("[0-9]+", ""))
                .filter(name -> name.startsWith("Workflow ") || name.startsWith("LocalActivity") || name.startsWith("grpc-connection-manager"))
                .collect(Collectors.groupingBy(name -> name, Collectors.counting()));
    }

    private static void ready(TemporalLink link) {
        await("ready").atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(50)).until(() -> link.health().getStatus().equals(Status.UP));
    }

    private static RideRequest ride() {
        return new RideRequest(UUID.randomUUID(), 0, 0, Instant.now().plusSeconds(60));
    }

    private void search(Searches searches, RideRequest ride) {
        await().atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(100)).ignoreExceptions().until(() -> {
            searches.start(ride);
            return true;
        });
        await("its driver is asked").atMost(Duration.ofSeconds(3)).pollInterval(Duration.ofMillis(20)).until(() -> offers.containsKey(ride.rideId()));
    }

    private final class Steps implements SearchSteps {

        @Override
        public Found nearby(RideRequest ride, int radiusMetres, int limit) {
            looks.merge(ride.rideId(), 1, Integer::sum);
            return new Found("85bcc223fffffff", 1, 1, List.of(new Candidate("dee", 100)));
        }

        @Override
        public void joinBatch(String region, Duration window, Rider rider) {
            throw new IllegalStateException("no batch: the own nearest, then");
        }

        @Override
        public OfferAnswer offer(UUID rideId, UUID offerId, String driverId, FoundBy search) {
            offers.merge(rideId, 1, Integer::sum);
            return rideId.equals(open.rideId()) ? new OfferAnswer(OfferAnswer.Result.OFFERED, open.matchBy())
                    : OfferAnswer.of(OfferAnswer.Result.RIDE_CLOSED);
        }

        @Override
        public OfferState withdraw(UUID rideId, UUID offerId) {
            return null;
        }

        @Override
        public void giveUp(UUID rideId) {
        }

        @Override
        public List<String> pair(List<Rider> riders, List<String> justChosen) {
            return List.of();
        }
    }
}
