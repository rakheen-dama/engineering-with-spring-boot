package com.engineeringwithspringboot.showcase.strava.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpRequest.BodyPublishers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * A service that takes the connection and then reads nothing: the kernel accepts for it, its buffers fill, and the
 * gateway can't get rid of the rest of the body. No read timeout runs while it is writing, so it needs a limit of its own.
 */
@TestPropertySource(properties = {"gateway.exchange-timeout=2s", "spring.http.clients.read-timeout=60s",      // so it can't be this one
        "API_MAX_POINTS_BODY_SIZE=4MB"})                              // more than the buffers on the way take
class StuckServiceTest extends EdgeTest {

    private static final ServerSocket STUCK = neverReads();

    @DynamicPropertySource
    static void stuckActivityService(DynamicPropertyRegistry registry) {
        registry.add("gateway.services.activity-service.url", () -> "http://127.0.0.1:" + STUCK.getLocalPort());
    }

    @Test
    void aBodyThatNobodyReadsIsAGatewayTimeout() {
        var points = request("PUT", POINTS, ADA).PUT(BodyPublishers.ofByteArray(new byte[3_900_000])).timeout(Duration.ofSeconds(20));

        assertRefused(send(points), 504, "upstream-timeout");

        assertThat(get("/api/leaderboards/RUN", ADA).statusCode()).as("the others").isEqualTo(200);
    }

    private static ServerSocket neverReads() {
        try {
            var socket = new ServerSocket();
            socket.setReceiveBufferSize(4096);               // before it is bound: what the kernel takes in for it
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            return socket;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
