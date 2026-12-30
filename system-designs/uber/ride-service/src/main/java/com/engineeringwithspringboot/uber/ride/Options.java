package com.engineeringwithspringboot.uber.ride;

import com.engineeringwithspringboot.uber.ride.assign.Assignment;
import com.engineeringwithspringboot.uber.ride.assign.ConditionalAssignment;
import com.engineeringwithspringboot.uber.ride.assign.TrustLockAssignment;
import com.engineeringwithspringboot.uber.ride.domain.Drivers;
import com.engineeringwithspringboot.uber.ride.domain.Maps;
import com.engineeringwithspringboot.uber.ride.domain.RideEvents;
import com.engineeringwithspringboot.uber.ride.handoff.DirectHandoff;
import com.engineeringwithspringboot.uber.ride.handoff.Handoff;
import com.engineeringwithspringboot.uber.ride.handoff.OutboxHandoff;
import com.engineeringwithspringboot.uber.ride.publish.Outbox;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

/** The episodes' options, each chosen by one property (RideProperties). */
@Configuration
class Options {

    @Bean
    Assignment assignment(RideProperties properties, JdbcClient db, Drivers drivers, RideEvents events) {
        return switch (properties.assign()) {
            case TRUST_LOCK -> new TrustLockAssignment(db, drivers, events);
            case CONDITIONAL -> new ConditionalAssignment(db, drivers, events);
        };
    }

    @Bean
    Handoff handoff(RideProperties properties, Outbox outbox, RestClient.Builder http) {
        return switch (properties.handoff()) {
            case DIRECT -> new DirectHandoff(client(http, properties.matchingUrl()));
            case OUTBOX -> new OutboxHandoff(outbox, properties.topics().requests());
        };
    }

    @Bean
    Maps maps(RideProperties properties, RestClient.Builder http) {
        return new Maps(client(http, properties.mapsUrl()));
    }

    /** Every call to somebody else has a timeout. */
    private static RestClient client(RestClient.Builder http, URI url) {
        var requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        return http.clone().baseUrl(url.toString()).requestFactory(requests).build();
    }
}
