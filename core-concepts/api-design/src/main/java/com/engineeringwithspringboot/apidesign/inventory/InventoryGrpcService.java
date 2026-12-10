package com.engineeringwithspringboot.apidesign.inventory;

import com.engineeringwithspringboot.apidesign.inventory.grpc.InventoryGrpc.InventoryImplBase;
import com.engineeringwithspringboot.apidesign.inventory.grpc.SeatCheck;
import com.engineeringwithspringboot.apidesign.inventory.grpc.SeatStatus;
import com.engineeringwithspringboot.apidesign.inventory.grpc.SeatStatuses;
import io.grpc.stub.StreamObserver;
import org.springframework.stereotype.Service;

/** The same check over gRPC: protobuf messages on HTTP/2, on its own port. {@link ServiceKey} checks the caller. */
@Service
class InventoryGrpcService extends InventoryImplBase {

    private final Seats seats;

    InventoryGrpcService(Seats seats) {
        this.seats = seats;
    }

    @Override
    public void checkSeats(SeatCheck request, StreamObserver<SeatStatuses> response) {
        var reply = SeatStatuses.newBuilder();
        seats.check(request.getEventId(), request.getTicketIdsList()).forEach((id, available) ->
                reply.addSeats(SeatStatus.newBuilder().setTicketId(id).setAvailable(available)));
        response.onNext(reply.build());
        response.onCompleted();
    }
}
