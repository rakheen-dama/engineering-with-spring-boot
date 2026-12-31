package com.engineeringwithspringboot.showcase.uber.matching.outside;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.OurMistake;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** The push provider. A push only says that there is something to look at: nothing about the rider leaves Kerbline. */
@Component
public class PushClient {

    private static final int TRIES = 2;

    record Push(UUID offerId, Instant expiresAt) {
    }

    private final Peer provider;

    PushClient(MatchingProperties properties, RestClient.Builder http) {
        this.provider = new Peer("The push provider", false, properties.city(), http);
    }

    /** False: refused or not answered, twice. It may have reached the phone all the same. */
    public boolean push(String driverId, UUID offerId, Instant expiresAt) {
        for (int i = 0; i < TRIES; i++) {
            try {
                provider.ask(http -> http.post().uri("/push/{driver}", driverId).contentType(MediaType.APPLICATION_JSON)
                        .body(new Push(offerId, expiresAt)).retrieve().toBodilessEntity());
                return true;
            } catch (NoAnswer e) {
                // once more
            } catch (OurMistake e) {
                return false;
            }
        }
        return false;
    }
}
