package com.engineeringwithspringboot.showcase.uber.ride.rides;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties;
import com.engineeringwithspringboot.showcase.uber.ride.support.Http;
import com.engineeringwithspringboot.showcase.uber.ride.support.OutageLog;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Asks location-service where a car is, once and for a second: the page asks again in two. */
@Component
class CarPositions {

    /** {@code seenAt}: when the phone last said so, by location-service's clock. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Position(Double lat, Double lng, Instant seenAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Answer(Position position) {
    }

    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(CarPositions.class), "location-service");
    private final RestClient location;

    CarPositions(RestClient.Builder builder, RideProperties properties) {
        this.location = Http.client(builder, properties.location(), Duration.ofSeconds(1));
    }

    /** Null if nothing has been heard of the car. */
    Position of(String driverId) {
        try {
            var answer = location.get().uri("/internal/drivers/{driver}/position", driverId).retrieve().body(Answer.class);
            if (answer == null) {
                throw new RestClientException("an empty answer");
            }
            log.answered();
            return answer.position();
        } catch (RestClientException e) {
            if (!OutageLog.saidSo(e)) {
                log.failed(e);
            }
            throw new Refused(Code.CAR_UNAVAILABLE);
        }
    }
}
