package com.engineeringwithspringboot.showcase.uber.matching.outside;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.BatchWorkflow;
import com.engineeringwithspringboot.showcase.uber.matching.search.Found;
import com.engineeringwithspringboot.showcase.uber.matching.search.FoundBy;
import com.engineeringwithspringboot.showcase.uber.matching.search.Ids;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferAnswer.Result;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState;
import com.engineeringwithspringboot.showcase.uber.matching.search.OfferState.Outcome;
import com.engineeringwithspringboot.showcase.uber.matching.search.Pairs;
import com.engineeringwithspringboot.showcase.uber.matching.search.RideRequest;
import com.engineeringwithspringboot.showcase.uber.matching.search.Rider;
import com.engineeringwithspringboot.showcase.uber.matching.search.SearchSteps;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The steps of a search, each a call or two. What fails is thrown: Temporal tries again, or tells the search (contracts/matching.md). */
@Component
public class OutsideSteps implements SearchSteps {

    private final LocationClient location;
    private final RideClient rides;
    private final PushClient push;
    private final WorkflowClient temporal;
    private final Pairs pairs;
    private final String taskQueue;

    OutsideSteps(LocationClient location, RideClient rides, PushClient push, WorkflowClient temporal, MatchingProperties properties) {
        this.location = location;
        this.rides = rides;
        this.push = push;
        this.temporal = temporal;
        this.pairs = new Pairs(location::nearby, rides::taken);
        this.taskQueue = properties.temporal().taskQueue();
    }

    @Override
    public Found nearby(RideRequest ride, int radiusMetres, int limit) {
        return location.nearby(ride, radiusMetres, limit);
    }

    /** One open workflow per id: whichever rider comes first starts the batch, the others find it. */
    @Override
    public void joinBatch(String region, Duration window, Rider rider) {
        var batch = temporal.newWorkflowStub(BatchWorkflow.class,
                WorkflowOptions.newBuilder().setTaskQueue(taskQueue).setWorkflowId(Ids.batch(region)).build());
        var request = temporal.newSignalWithStartRequest();
        request.add(batch::run, window, List.<Rider>of());
        request.add(batch::join, rider);
        temporal.signalWithStart(request);
    }

    /** The same offerId again, after a crash: ride-service says how it stands, and an open one is pushed again. The phone shows it once. */
    @Override
    public OfferAnswer offer(UUID rideId, UUID offerId, String driverId, FoundBy search) {
        var made = rides.offer(rideId, offerId, driverId, search);
        if (made.refusal() != null) {
            return OfferAnswer.of(made.refusal());
        }
        var offer = made.offer();
        if (offer.outcome() == Outcome.ACCEPTED || offer.outcome() == Outcome.DECLINED) {
            return new OfferAnswer(Result.OFFERED, offer.expiresAt());
        }
        boolean open = offer.outcome() == null && !offer.over();
        return open && push.push(driverId, offerId, offer.expiresAt()) ? new OfferAnswer(Result.OFFERED, offer.expiresAt())
                : OfferAnswer.of(Result.NOT_PUSHED);
    }

    @Override
    public OfferState withdraw(UUID rideId, UUID offerId) {
        return rides.withdraw(rideId, offerId);
    }

    @Override
    public void giveUp(UUID rideId) {
        rides.giveUp(rideId);
    }

    @Override
    public List<String> pair(List<Rider> riders, List<String> justChosen) {
        return pairs.choose(riders, justChosen);
    }
}
