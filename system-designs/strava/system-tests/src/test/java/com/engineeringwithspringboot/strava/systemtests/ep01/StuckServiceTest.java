package com.engineeringwithspringboot.strava.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import com.engineeringwithspringboot.strava.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

/**
 * A service that takes the connection and then reads nothing: the kernel accepts for it, its buffers fill, and the
 * gateway can't get rid of the rest of the body. No read timeout runs while it is writing, so it needs a limit of its own.
 */
class StuckServiceTest extends SystemTest {

    private final ServerSocket stuck = neverReads();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.GATEWAY, "gateway.services.live", "http://127.0.0.1:" + stuck.getLocalPort())
                .set(Service.GATEWAY, "gateway.exchange-timeout", "2s")
                .set(Service.GATEWAY, "spring.http.clients.read-timeout", "60s");      // so it can't be this one
    }

    @Test
    void aBodyThatNobodyReadsIsAGatewayTimeout() throws Exception {
        var upload = HttpRequest.newBuilder(URI.create(system.uri(Service.GATEWAY) + "/v1/athletes/ada/live"))
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofByteArray(new byte[900_000])).build();
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var sent = System.nanoTime();
            assertThat(http.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(504);
            assertThat(Duration.ofNanos(System.nanoTime() - sent)).as("time until the 504")
                    .isBetween(Duration.ofSeconds(2), Duration.ofSeconds(8));
        }
    }

    @AfterAll
    void stopBeingStuck() throws IOException {
        stuck.close();
    }

    private static ServerSocket neverReads() {
        try {
            var socket = new ServerSocket();
            socket.setReceiveBufferSize(4096);               // before it is bound: what the kernel takes in for it
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            return socket;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
