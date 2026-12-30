package com.engineeringwithspringboot.uber.city.phone;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.city.phone.Phone.Behaviour;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For people and load tests: put drivers on the road and make them difficult. */
@RestController
class DriversController {

    record Driver(String driverId, double lat, double lng, int pings, int offers, String rideId) {
    }

    private final Phones phones;

    DriversController(Phones phones) {
        this.phones = phones;
    }

    /** {@code silentPercent} of them never answer; the others say yes, and are free again after {@code rideSeconds}. */
    @PostMapping("/drivers")
    @ResponseStatus(HttpStatus.CREATED)
    void add(@RequestParam(defaultValue = "driver") String prefix, @RequestParam(defaultValue = "50") int count,
             @RequestParam(defaultValue = "-26.2041") double lat, @RequestParam(defaultValue = "28.0473") double lng,
             @RequestParam(defaultValue = "3000") double radiusMetres, @RequestParam(defaultValue = "0") int silentPercent,
             @RequestParam(defaultValue = "2000") long thinkMillis, @RequestParam(defaultValue = "20") long rideSeconds) {
        for (int i = 0; i < count; i++) {
            phones.simulated(prefix + "-" + i, new Place(lat, lng), radiusMetres)
                    .behaves(i * 100 < silentPercent * count ? Behaviour.SILENT : Behaviour.ACCEPT)
                    .thinksFor(Duration.ofMillis(thinkMillis)).ridesTake(Duration.ofSeconds(rideSeconds));
        }
    }

    @GetMapping("/drivers")
    List<Driver> all() {
        return phones.all().stream().map(DriversController::view).toList();
    }

    @PostMapping("/drivers/{driverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@PathVariable String driverId, @RequestParam(required = false) Behaviour behaviour,
                @RequestParam(required = false) Boolean online) {
        phones.find(driverId).ifPresent(phone -> {
            if (behaviour != null) {
                phone.behaves(behaviour);
            }
            if (online != null) {
                phone.online(online);
            }
        });
    }

    @DeleteMapping("/drivers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void everybodyGoesHome() {
        phones.clear();
    }

    private static Driver view(Phone phone) {
        var place = phone.place();
        return new Driver(phone.driverId(), place.lat(), place.lng(), phone.pings(), phone.offers().size(),
                phone.rideId() == null ? null : phone.rideId().toString());
    }
}
