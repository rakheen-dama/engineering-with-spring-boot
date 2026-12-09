package com.engineeringwithspringboot.temporal.dispatch;

public class RideWorkflowImpl implements RideWorkflow {

    private final OfferRound round = new OfferRound();

    @Override
    public String dispatch(RideRequest ride) {
        return round.dispatch(ride);
    }

    @Override
    public void validateRespond(DriverAnswer answer) {
        round.validate(answer);
    }

    @Override
    public void respond(DriverAnswer answer) {
        round.answer(answer);
    }
}
