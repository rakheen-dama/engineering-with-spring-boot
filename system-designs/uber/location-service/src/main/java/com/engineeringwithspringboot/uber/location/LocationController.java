package com.engineeringwithspringboot.uber.location;

import com.engineeringwithspringboot.uber.location.LocationStore.Nearby;
import com.engineeringwithspringboot.uber.location.LocationStore.Ping;
import com.engineeringwithspringboot.uber.location.shard.Regions;
import io.lettuce.core.RedisException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Pings from the phones, and "who is near?" from matching-service (the gateway doesn't route that one). */
@RestController
class LocationController {

    private static final Logger log = LoggerFactory.getLogger(LocationController.class);

    record Position(String session, long seq, double lat, double lng) {
    }

    /** {@code region}: which part of the world was asked about; matching groups riders by it (episode 11). */
    record Found(String region, List<Nearby> drivers) {
    }

    private final LocationStore store;
    private final Regions regions;

    LocationController(LocationStore store, Regions regions) {
        this.store = store;
        this.regions = regions;
    }

    /** Whose position it is comes from the caller's identity, never from the body. */
    @PostMapping("/v1/drivers/location")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ping(@RequestHeader("X-User-Id") String driver, @RequestBody Position at) {
        if (at.session() == null || at.session().length() > 40) {
            throw new IllegalArgumentException("session is required, 40 characters at most");
        }
        checkPlace(at.lat(), at.lng());
        store.ping(new Ping(driver, at.session(), at.seq(), at.lat(), at.lng()));
    }

    @GetMapping("/internal/drivers/nearby")
    Found nearby(@RequestParam double lat, @RequestParam double lng, @RequestParam int radiusMetres,
                 @RequestParam int limit) {
        checkPlace(lat, lng);
        if (radiusMetres < 1 || radiusMetres > 50_000 || limit < 1 || limit > 1_000) {
            throw new IllegalArgumentException("a radius up to 50 km and up to 1,000 drivers");
        }
        return new Found(regions.of(lat, lng), store.nearby(lat, lng, radiusMetres, limit));
    }

    private static void checkPlace(double lat, double lng) {
        if (!(Math.abs(lat) <= 85.05112878) || !(Math.abs(lng) <= 180)) {      // what GEOADD takes
            throw new IllegalArgumentException("not a place we serve");
        }
    }

    @ExceptionHandler
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    /** "I can't say" is not "nobody is there": a search that couldn't ask every shard it needs fails. */
    @ExceptionHandler({RedisException.class, DataAccessException.class})
    ProblemDetail unavailable(Exception e) {
        log.warn("positions can't be reached: {}", e.toString());
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "try again shortly");
    }
}
