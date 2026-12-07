package com.engineeringwithspringboot.realtimeupdates.client;

import java.net.URI;
import java.time.Duration;
import java.util.function.Supplier;

/** Which test client speaks to which strategy. */
public final class Transports {

    /** How often a polling client asks. One second is a common choice; see LatencyContractTest. */
    public static final Duration POLL_INTERVAL = Duration.ofSeconds(1);

    public static RoomClient open(String strategy, long roomId, Supplier<URI> base) {
        return open(strategy, roomId, base, "", POLL_INTERVAL);
    }

    public static RoomClient open(String strategy, long roomId, Supplier<URI> base, String user, Duration pollInterval) {
        RoomClient client = switch (strategy) {
            case "poll-naive", "poll" -> new PollingClient(base, strategy, roomId, pollInterval);
            case "long-poll" -> new PollingClient(base, strategy, roomId, Duration.ZERO);
            case "sse-naive", "sse" -> new SseClient(base, strategy, roomId, user);
            case "websocket-naive", "websocket" -> new SocketClient(base, strategy, roomId);
            default -> throw new IllegalArgumentException("no client for " + strategy);
        };
        return client.start();
    }

    private Transports() {
    }
}
