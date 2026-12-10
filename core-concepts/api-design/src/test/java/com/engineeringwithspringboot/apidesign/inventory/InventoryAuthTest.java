package com.engineeringwithspringboot.apidesign.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.apidesign.ApiDesignTest;
import com.engineeringwithspringboot.apidesign.inventory.grpc.InventoryGrpc;
import com.engineeringwithspringboot.apidesign.inventory.grpc.SeatCheck;
import com.engineeringwithspringboot.apidesign.support.Api;
import com.engineeringwithspringboot.apidesign.support.TestSupport.GrpcPort;
import com.engineeringwithspringboot.apidesign.support.Tokens;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The internal service answers our services only: an API key with the {@code service} role, on both transports. */
@ApiDesignTest
class InventoryAuthTest {

    @Autowired Api api;
    @Autowired Tokens tokens;
    @Autowired GrpcPort grpcPort;

    static final String CHECK = "{\"eventId\":2,\"ticketIds\":[1]}";

    @Test
    void restWantsAServiceKey() {
        assertThat(api.post("/internal/seats/check", CHECK).status()).isEqualTo(401);
        assertThat(api.post("/internal/seats/check", CHECK, tokens.bearer("alice")).status()).isEqualTo(403);
        assertThat(api.post("/internal/seats/check", CHECK, "X-Api-Key", "partner-test-key-1").status()).isEqualTo(403);
        assertThat(api.post("/internal/seats/check", CHECK, "X-Api-Key", "inventory-test-key-1").status()).isEqualTo(200);
    }

    @Test
    void grpcWantsAServiceKey() {
        var channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcPort.port()).usePlaintext().build();
        try {
            var stub = InventoryGrpc.newBlockingStub(channel);
            assertThatThrownBy(() -> stub.checkSeats(SeatCheck.newBuilder().setEventId(2).addTicketIds(1).build()))
                    .isInstanceOfSatisfying(StatusRuntimeException.class,
                            e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
        } finally {
            channel.shutdownNow();
        }
    }
}
