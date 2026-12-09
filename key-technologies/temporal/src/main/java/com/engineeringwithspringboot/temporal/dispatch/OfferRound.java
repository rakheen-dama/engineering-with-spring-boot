package com.engineeringwithspringboot.temporal.dispatch;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * Workflow code shared by both dispatchers: offer the ride to one driver at a time, wait on a
 * durable timer for the answer, move on after a decline or a timeout. Answers arrive as updates,
 * so a driver answering an offer that has closed is told so (episode 6).
 */
final class OfferRound {

    private final DispatchActivities activities = Workflow.newActivityStub(DispatchActivities.class,
            ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(5)).build());

    private String openRide;
    private String openDriver;
    private Boolean answer;

    /** @return the driver who accepted, or null */
    String dispatch(RideRequest ride) {
        for (var driver : ride.candidates()) {
            openRide = ride.rideId();
            openDriver = driver;
            answer = null;
            activities.offer(ride.rideId(), ride.city(), driver);
            var answered = Workflow.await(ride.offerFor(), () -> answer != null);
            openRide = null;
            openDriver = null;
            if (answered && answer) {
                activities.assign(ride.rideId(), driver);
                return driver;
            }
        }
        activities.noDriver(ride.rideId());
        return null;
    }

    void validate(DriverAnswer answer) {
        if (!answer.rideId().equals(openRide) || !answer.driverId().equals(openDriver)) {
            throw new IllegalStateException("no open offer of " + answer.rideId() + " to " + answer.driverId());
        }
    }

    void answer(DriverAnswer answer) {
        this.answer = answer.accept();
    }
}
