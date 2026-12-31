package com.engineeringwithspringboot.showcase.uber.matching.search;

import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.DRIVER_BUSY;
import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.NOT_PUSHED;
import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.OFFERED;
import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.OFFER_OPEN;
import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.RIDE_CLOSED;
import static com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result.TOO_LATE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState.Outcome;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.WorkerFactoryOptions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** contracts/matching.md, "A search", with Temporal's test server, whose time is skipped. Seconds are counted from the request. */
class SearchLogicTest {

    private static final Rules RULES = new Rules(Duration.ofSeconds(2), Duration.ofSeconds(1), 3_000, 10_000, 10, Duration.ofSeconds(5));

    /** Something the search did, and when. */
    private record Did(String what, double second) {
    }

    private final List<Did> did = new CopyOnWriteArrayList<>();
    private final List<Integer> radii = new CopyOnWriteArrayList<>();
    private final List<FoundBy> foundBy = new CopyOnWriteArrayList<>();
    private final RideRequest[] ride = new RideRequest[1];
    private TestWorkflowEnvironment temporal;
    private long began;

    // What the outside answers; each test changes what it is about.
    private Function<Integer, List<Candidate>> near = radius -> List.of(new Candidate("eli", 100), new Candidate("dee", 300));
    private BiFunction<String, UUID, OfferAnswer> offer = (driver, id) -> offered(10);
    private Function<String, OfferState> withdrawal = driver -> new OfferState(Outcome.WITHDRAWN, false, at(10));
    private Function<Rider, String> pairing = rider -> near.apply(3_000).stream().map(Candidate::driverId)
            .filter(d -> !rider.passedOver().contains(d)).findFirst().orElse(null);
    private boolean batchIsThere = true;
    private final AtomicInteger joined = new AtomicInteger();
    private Consumer<List<Rider>> paired = riders -> {
    };

    @BeforeEach
    void start() {
        temporal = TestWorkflowEnvironment.newInstance(TestEnvironmentOptions.newBuilder()
                .setWorkerFactoryOptions(WorkerFactoryOptions.newBuilder().setUsingVirtualWorkflowThreads(true).build()).build());
        var worker = temporal.newWorker("matching");
        worker.registerWorkflowImplementationTypes(MatchWorkflowImpl.class, BatchWorkflowImpl.class);
        worker.registerActivitiesImplementations(new Outside());
        temporal.start();
        began = temporal.currentTimeMillis();
        ride[0] = new RideRequest(UUID.randomUUID(), 0, 0, Instant.ofEpochMilli(began).plusSeconds(60));
    }

    @AfterEach
    void stop() {
        temporal.close();
    }

    /** Gap 7: a slow push has used up six of the ten seconds. The next one is asked at the offer's own end. */
    @Test
    void itWaitsUntilTheOffersOwnEnd() {
        offer = (driver, id) -> offered(4);
        match();
        assertThat(asked()).containsExactly("eli", "dee");
        assertThat(when("offer dee") - when("offer eli")).as("4 s, and the batch's 2 s").isBetween(5.5, 7.5);
    }

    @Test
    void aNoToAnEarlierOfferDoesNotEndThisOne() {
        var ids = new ArrayList<UUID>();
        offer = (driver, id) -> {
            ids.add(id);
            if (driver.equals("eli")) {
                later(1, search -> search.signal("declined", id.toString()));
            } else {
                later(1, search -> search.signal("declined", ids.getFirst().toString()));
            }
            return offered(10);
        };
        near = radius -> List.of(new Candidate("eli", 100), new Candidate("dee", 300), new Candidate("finn", 500));
        match();
        assertThat(asked()).containsExactly("eli", "dee", "finn");
        assertThat(when("offer dee") - when("offer eli")).as("Eli said no after a second").isBetween(2.5, 4.5);
        assertThat(when("offer finn") - when("offer dee")).as("Dee said nothing").isGreaterThan(11);
    }

    @Test
    void itEndsWhenTheRideIsClosedAndDoesNotGiveUp() {
        offer = (driver, id) -> {
            later(3, search -> search.signal("closed"));
            return offered(10);
        };
        match();
        assertThat(asked()).containsExactly("eli");
        assertThat(did).extracting(Did::what).doesNotContain("give up");
        assertThat(ended()).as("three seconds after the offer").isLessThan(8);
    }

    /** Gap 5: with less than five seconds left it asks nobody, and waits for the end. */
    @Test
    void nobodyIsAskedInTheLastSeconds() {
        ride[0] = new RideRequest(UUID.randomUUID(), 0, 0, Instant.ofEpochMilli(began).plusSeconds(18));
        near = radius -> List.of(new Candidate("eli", 100), new Candidate("dee", 300), new Candidate("finn", 500));
        match();
        assertThat(asked()).as("Eli until second 12, then a batch until 14").containsExactly("eli");
        assertThat(when("give up")).isBetween(18.0, 19.0);
    }

    /** The same said by ride-service, whose clock decides. */
    @Test
    void tooLate() {
        offer = (driver, id) -> OfferAnswer.of(TOO_LATE);
        match();
        assertThat(asked()).containsExactly("eli");
        assertThat(looks()).isEqualTo(1);
        assertThat(when("give up")).isBetween(60.0, 61.0);
    }

    @Test
    void theRideIsClosedAlready() {
        offer = (driver, id) -> OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("eli");
        assertThat(did).extracting(Did::what).doesNotContain("give up");
        assertThat(ended()).isLessThan(5);
    }

    /** Nobody is noted: after a pause the same driver is asked. */
    @Test
    void anotherOfferIsOpen() {
        offer = (driver, id) -> asked().size() < 4 ? OfferAnswer.of(OFFER_OPEN) : OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("eli", "eli", "eli", "eli");
        assertThat(when("offer eli", 3)).as("three pauses and four batches").isGreaterThan(10);
    }

    @Test
    void whoIsBusyIsPassedOverUntilNobodyElseIsLeft() {
        offer = (driver, id) -> asked().size() < 4 ? OfferAnswer.of(DRIVER_BUSY) : OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("eli", "dee", "eli", "dee");
    }

    /** Gap 6: the push failed. The offer is withdrawn, the next one is asked, and Eli again later: the push may be back. */
    @Test
    void aFailedPushIsWithdrawn() {
        offer = (driver, id) -> asked().size() < 3 ? OfferAnswer.of(NOT_PUSHED) : OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(did).extracting(Did::what).filteredOn(what -> !what.equals("look"))
                .containsExactly("offer eli", "withdraw", "offer dee", "withdraw", "offer eli");
    }

    @Test
    void anOfferThatHadEndedBeforeThePushIsNotRepeated() {
        offer = (driver, id) -> driver.equals("eli") ? OfferAnswer.of(NOT_PUSHED) : offered(10);
        withdrawal = driver -> new OfferState(Outcome.WITHDRAWN, true, at(0));
        match();
        assertThat(asked()).containsExactly("eli", "dee");
    }

    /** The push came through all the same: the driver's answer counts. */
    @Test
    void acceptedBeforeItWasWithdrawn() {
        offer = (driver, id) -> OfferAnswer.of(NOT_PUSHED);
        withdrawal = driver -> {
            later(2, search -> search.signal("closed"));
            return new OfferState(Outcome.ACCEPTED, false, at(9));
        };
        match();
        assertThat(asked()).containsExactly("eli");
        assertThat(did).extracting(Did::what).doesNotContain("give up");
    }

    @Test
    void declinedBeforeItWasWithdrawnOrNobodyKnows() {
        offer = (driver, id) -> OfferAnswer.of(NOT_PUSHED);
        withdrawal = driver -> {
            if (asked().size() == 1) {
                return new OfferState(Outcome.DECLINED, false, at(9));
            }
            throw new OurMistake("ride-service", "test");
        };
        match();
        assertThat(asked()).as("neither is asked again").containsExactly("eli", "dee");
    }

    /** "I can't say" isn't "nobody": the radius stays, and there is a pause between two looks. */
    @Test
    void locationServiceCannotSay() {
        near = radius -> {
            throw new IllegalStateException("can't say");
        };
        match();
        assertThat(radii).containsOnly(3_000);
        assertThat(looks()).as("one a second").isBetween(45, 60);
        assertThat(asked()).isEmpty();
        assertThat(when("give up")).isBetween(60.0, 61.0);
    }

    @Test
    void nobodyIsThereSoItLooksFurther() {
        near = radius -> List.of();
        match();
        assertThat(radii.subList(0, 4)).containsExactly(3_000, 6_000, 10_000, 10_000);
        assertThat(looks()).isBetween(45, 60);
    }

    /** A 4xx is a mistake of ours: tried once, then a pause. A 5xx is tried again under the same id. */
    @Test
    void anOfferThatFails() {
        var ids = new ArrayList<UUID>();
        offer = (driver, id) -> {
            ids.add(id);
            return switch (ids.size()) {
                case 1 -> throw new OurMistake("ride-service", "test");
                case 2, 3 -> throw new IllegalStateException("no answer");
                default -> OfferAnswer.of(RIDE_CLOSED);
            };
        };
        match();
        assertThat(ids).hasSize(4);
        assertThat(ids.get(1)).isNotEqualTo(ids.get(0)).isEqualTo(ids.get(2)).isEqualTo(ids.get(3));
    }

    /** A batch that can't choose isn't a batch that has nobody: the riders go on with what they found themselves, one after the other. */
    @Test
    void theBatchFails() {
        pairing = rider -> {
            throw new IllegalStateException("ride-service doesn't say who is taken");
        };
        offer = (driver, id) -> driver.equals("eli") ? OfferAnswer.of(DRIVER_BUSY) : OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("eli", "dee");
        assertThat(looks()).as("no new look between the two").isEqualTo(1);
        assertThat(foundBy).extracting(FoundBy::metres).containsExactly(100, 300);
    }

    @Test
    void theBatchDoesNotAnswer() {
        batchIsThere = false;
        offer = (driver, id) -> OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("eli");
        assertThat(when("offer eli")).as("10 s, then the own nearest").isBetween(10.0, 12.0);
    }

    /** It chose somebody who wasn't among the own ones: nobody here knows how far they are. */
    @Test
    void theBatchChoosesSomebodyElse() {
        pairing = rider -> "finn";
        offer = (driver, id) -> OfferAnswer.of(RIDE_CLOSED);
        match();
        assertThat(asked()).containsExactly("finn");
        assertThat(foundBy).containsExactly(new FoundBy("85bcc223fffffff", 1, 1, null));
    }

    /** The batch has nobody left for this rider: as if nobody was there. */
    @Test
    void theBatchHasNobody() {
        pairing = rider -> null;
        match();
        assertThat(asked()).isEmpty();
        assertThat(radii.subList(0, 3)).containsExactly(3_000, 6_000, 10_000);
    }

    /** Somebody cancels while the batch chooses: the others get their drivers. And who joins twice is in it once. */
    @Test
    void aRiderLeavesTheBatch() {
        var rounds = new ArrayList<List<UUID>>();
        var client = temporal.getWorkflowClient();
        var ben = new RideRequest(UUID.randomUUID(), 0, 0, ride[0].matchBy());
        paired = riders -> {
            rounds.add(riders.stream().map(r -> r.ride().rideId()).toList());
            if (rounds.size() == 1) {
                search(ride[0]).signal("closed");
                search(ride[0]).getResult(Void.class);
            }
        };
        offer = (driver, id) -> OfferAnswer.of(RIDE_CLOSED);
        // The simulated clock runs on once somebody waits for a result: not before both are in the batch, or Ben's window is over.
        // One after the other: of two who make the batch at the same moment the test server refuses one.
        WorkflowClient.start(stub(client, ben)::match, ben, RULES);
        await().until(() -> joined.get() == 1);
        WorkflowClient.start(stub(client, ride[0])::match, ride[0], RULES);
        await().until(() -> joined.get() == 2);
        search(ride[0]).getResult(Void.class);
        search(ben).getResult(Void.class);
        assertThat(rounds.getFirst()).containsExactlyInAnyOrder(ride[0].rideId(), ben.rideId());
        assertThat(asked()).as("only Ben's").hasSize(1);
    }

    @Test
    void whoJoinsTwiceIsInItOnce() {
        var rounds = new ArrayList<List<String>>();
        paired = riders -> rounds.add(riders.stream().map(Rider::round).toList());
        var batch = temporal.getWorkflowClient().newWorkflowStub(BatchWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue("matching").setWorkflowId("batch-x").build());
        var request = temporal.getWorkflowClient().newSignalWithStartRequest();
        request.add(batch::run, Duration.ofSeconds(2), List.<Rider>of());
        request.add(batch::join, new Rider(ride[0], "first", 3_000, List.of()));
        temporal.getWorkflowClient().signalWithStart(request);
        batch.join(new Rider(ride[0], "first", 3_000, List.of()));
        batch.join(new Rider(ride[0], "second", 3_000, List.of()));
        WorkflowStub.fromTyped(batch).getResult(Void.class);
        assertThat(rounds).containsExactly(List.of("second"));
    }

    /** Runs the search to its end. */
    private void match() {
        stub(temporal.getWorkflowClient(), ride[0]).match(ride[0], RULES);
    }

    private static MatchWorkflow stub(WorkflowClient client, RideRequest ride) {
        return client.newWorkflowStub(MatchWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue("matching").setWorkflowId(Ids.search(ride.rideId())).build());
    }

    private WorkflowStub search(RideRequest ride) {
        return temporal.getWorkflowClient().newUntypedWorkflowStub(Ids.search(ride.rideId()));
    }

    private void later(int seconds, Consumer<WorkflowStub> what) {
        temporal.registerDelayedCallback(Duration.ofSeconds(seconds), () -> what.accept(search(ride[0])));
    }

    private OfferAnswer offered(int seconds) {
        return new OfferAnswer(OFFERED, at(seconds));
    }

    private Instant at(int seconds) {
        return Instant.ofEpochMilli(temporal.currentTimeMillis()).plusSeconds(seconds);
    }

    /** The test server's clock runs on once the search is over, so Temporal is asked. */
    private double ended() {
        return (search(ride[0]).describe().getCloseTime().toEpochMilli() - began) / 1000.0;
    }

    private double now() {
        return (temporal.currentTimeMillis() - began) / 1000.0;
    }

    private void did(String what) {
        did.add(new Did(what, now()));
    }

    private List<String> asked() {
        return did.stream().map(Did::what).filter(what -> what.startsWith("offer ")).map(what -> what.substring(6)).toList();
    }

    private int looks() {
        return radii.size();
    }

    private double when(String what) {
        return when(what, 0);
    }

    private double when(String what, int nth) {
        return did.stream().filter(d -> d.what().equals(what)).skip(nth).findFirst().orElseThrow().second();
    }

    private final class Outside implements SearchSteps {

        @Override
        public Found nearby(RideRequest ride, int radiusMetres, int limit) {
            radii.add(radiusMetres);
            did("look");
            return new Found("85bcc223fffffff", 1, 1, near.apply(radiusMetres));
        }

        @Override
        public void joinBatch(String region, Duration window, Rider rider) {
            if (!batchIsThere) {
                return;
            }
            var client = temporal.getWorkflowClient();
            var batch = client.newWorkflowStub(BatchWorkflow.class,
                    WorkflowOptions.newBuilder().setTaskQueue("matching").setWorkflowId(Ids.batch(region)).build());
            var request = client.newSignalWithStartRequest();
            request.add(batch::run, window, List.<Rider>of());
            request.add(batch::join, rider);
            client.signalWithStart(request);
            joined.incrementAndGet();
        }

        @Override
        public OfferAnswer offer(UUID rideId, UUID offerId, String driverId, FoundBy search) {
            did("offer " + driverId);
            foundBy.add(search);
            return offer.apply(driverId, offerId);
        }

        @Override
        public OfferState withdraw(UUID rideId, UUID offerId) {
            did("withdraw");
            return withdrawal.apply(asked().getLast());
        }

        @Override
        public void giveUp(UUID rideId) {
            did("give up");
        }

        @Override
        public List<String> pair(List<Rider> riders, List<String> justChosen) {
            paired.accept(riders);
            return new ArrayList<>(riders.stream().map(pairing).toList());
        }
    }
}
