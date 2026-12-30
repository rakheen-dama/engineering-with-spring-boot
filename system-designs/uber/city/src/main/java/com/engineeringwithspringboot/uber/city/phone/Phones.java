package com.engineeringwithspringboot.uber.city.phone;

import com.engineeringwithspringboot.uber.city.CityProperties;
import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.ping.AdaptivePings;
import com.engineeringwithspringboot.uber.city.ping.DistanceOnlyPings;
import com.engineeringwithspringboot.uber.city.ping.FixedPings;
import com.engineeringwithspringboot.uber.city.ping.PingPolicy;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** All drivers of the city. */
@Component
public class Phones {

    /** The part of town a simulated driver works in. */
    private record District(Place centre, double radius) {
    }

    private final Map<String, Phone> phones = new ConcurrentHashMap<>();
    private final Map<String, District> districts = new ConcurrentHashMap<>();
    private final Gateway gateway;
    private final CityProperties properties;
    private final PingPolicy policy;

    Phones(Gateway gateway, CityProperties properties) {
        this.gateway = gateway;
        this.properties = properties;
        this.policy = switch (properties.pings()) {
            case FIXED -> new FixedPings(properties.pingEvery());
            case DISTANCE_ONLY -> new DistanceOnlyPings(properties.pingMetres());
            case ADAPTIVE -> new AdaptivePings(properties.pingMetres(), properties.heartbeat());
        };
    }

    public Phone driver(String driverId, Place place) {
        var phone = new Phone(driverId, place, gateway, policy, properties.thinkTime());
        phones.put(driverId, phone);
        return phone;
    }

    Phone simulated(String driverId, Place centre, double radius) {
        var random = ThreadLocalRandom.current();
        var phone = driver(driverId, centre.plus(random.nextDouble(-radius, radius), random.nextDouble(-radius, radius)));
        districts.put(driverId, new District(centre, radius));
        return phone;
    }

    public Optional<Phone> find(String driverId) {
        return Optional.ofNullable(phones.get(driverId));
    }

    Collection<Phone> all() {
        return phones.values();
    }

    void clear() {
        phones.clear();
        districts.clear();
    }

    @Scheduled(fixedRate = 1_000)
    void secondPasses() {
        if (!properties.autoDrive()) {
            return;
        }
        var now = Instant.now();
        phones.forEach((id, phone) -> Thread.ofVirtual().start(() -> {
            var district = districts.get(id);
            if (district != null) {
                phone.wander(district.centre(), district.radius(), now, ThreadLocalRandom.current());
            }
        }));
    }
}
