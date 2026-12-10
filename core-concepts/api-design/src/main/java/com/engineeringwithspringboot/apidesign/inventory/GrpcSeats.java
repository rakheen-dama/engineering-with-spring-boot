package com.engineeringwithspringboot.apidesign.inventory;

import com.engineeringwithspringboot.apidesign.inventory.grpc.InventoryGrpc;
import com.engineeringwithspringboot.apidesign.inventory.grpc.SeatCheck;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.stereotype.Component;

/**
 * gRPC: a generated, typed stub over one HTTP/2 connection (channel {@code inventory}). Seat ids are packed
 * varints; header names and repeated values are compressed by HPACK after the first call.
 */
@Component("grpc")
class GrpcSeats implements SeatChecker {

    private final GrpcChannelFactory channels;
    private final InventoryProperties properties;
    private volatile InventoryGrpc.InventoryBlockingStub stub;

    GrpcSeats(GrpcChannelFactory channels, InventoryProperties properties) {
        this.channels = channels;
        this.properties = properties;
    }

    @Override
    public Map<Long, Boolean> check(long eventId, List<Long> ticketIds) {
        var reply = stub().checkSeats(SeatCheck.newBuilder().setEventId(eventId).addAllTicketIds(ticketIds).build());
        var seats = new LinkedHashMap<Long, Boolean>();
        reply.getSeatsList().forEach(seat -> seats.put(seat.getTicketId(), seat.getAvailable()));
        return seats;
    }

    /** Created on first use: the channel's target may only be known once the app has started (tests). */
    private InventoryGrpc.InventoryBlockingStub stub() {
        if (stub == null) {
            synchronized (this) {
                if (stub == null) {
                    var key = new Metadata();
                    key.put(ServiceKey.API_KEY, properties.apiKey());
                    stub = InventoryGrpc.newBlockingStub(channels.createChannel("inventory"))
                            .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(key));
                }
            }
        }
        return stub;
    }
}
