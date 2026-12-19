package com.engineeringwithspringboot.strava.phone;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The buttons of a phone, for curl and the demo page. {@code start} also sets off a simulated athlete: a GPS fix every
 * 2 seconds (a ride) or 5 (a run), in real time, until {@code stop}.
 */
@RestController
@CrossOrigin(origins = "${phone.demo-origin}")
@RequestMapping("/phones/{athleteId}")
class PhoneController {

    private static final int TEN_HOURS = 18_000;

    record Screen(String athleteId, boolean online, UUID recording, String state, int points, int distanceMeters,
                  int movingSeconds, int unsaved, long requests) {
    }

    private final Phones phones;
    private final Map<String, Thread> athletes = new ConcurrentHashMap<>();

    PhoneController(Phones phones) {
        this.phones = phones;
    }

    @GetMapping
    Screen screen(@PathVariable String athleteId) {
        var phone = phones.of(athleteId);
        return phone.current()
                .map(r -> new Screen(athleteId, phone.online(), r.id(), r.state().name(), r.points().size(),
                        r.distanceMeters(), r.movingSeconds(Instant.now()), phone.unsaved(), phone.requests()))
                .orElseGet(() -> new Screen(athleteId, phone.online(), null, null, 0, 0, 0, phone.unsaved(),
                        phone.requests()));
    }

    @PostMapping("/start")
    Screen start(@PathVariable String athleteId, @RequestParam(defaultValue = "RUN") String type,
                 @RequestParam(defaultValue = "true") boolean share) {
        if (!type.equals("RUN") && !type.equals("RIDE")) {
            throw new IllegalArgumentException("type must be RUN or RIDE");
        }
        var phone = phones.of(athleteId);
        var start = Instant.now();
        phone.start(type, share, start);
        athletes.compute(athleteId, (id, running) -> {
            if (running != null) {
                running.interrupt();
            }
            return Thread.ofVirtual().name("athlete-" + id).start(() -> move(phone, type, start));
        });
        return screen(athleteId);
    }

    private static void move(Phone phone, String type, Instant start) {
        var seed = start.toEpochMilli();
        var course = type.equals("RUN") ? Course.run(seed) : Course.ride(seed);
        var interval = Duration.ofSeconds(type.equals("RUN") ? 5 : 2);
        for (var fix : course.points(TEN_HOURS, interval, start)) {
            try {
                Thread.sleep(Duration.between(Instant.now(), fix.at()).isNegative() ? Duration.ZERO
                        : Duration.between(Instant.now(), fix.at()));
            } catch (InterruptedException e) {
                return;
            }
            phone.gps(fix);
        }
    }

    @PostMapping("/pause")
    Screen pause(@PathVariable String athleteId) {
        phones.of(athleteId).pause(Instant.now());
        return screen(athleteId);
    }

    @PostMapping("/resume")
    Screen resume(@PathVariable String athleteId) {
        phones.of(athleteId).resume(Instant.now());
        return screen(athleteId);
    }

    /** Ends the activity; the background sync saves it. */
    @PostMapping("/stop")
    Screen stop(@PathVariable String athleteId) {
        phones.of(athleteId).stop(Instant.now());
        var running = athletes.remove(athleteId);
        if (running != null) {
            running.interrupt();
        }
        return screen(athleteId);
    }

    @PostMapping("/network")
    Screen network(@PathVariable String athleteId, @RequestParam boolean online) {
        phones.of(athleteId).online(online);
        return screen(athleteId);
    }

    /** The battery runs out, and the phone is charged and opened again. The athlete kept moving. */
    @PostMapping("/crash")
    Screen crash(@PathVariable String athleteId) {
        var phone = phones.of(athleteId);
        phone.die();
        phone.reopen();
        return screen(athleteId);
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    ProblemDetail badRequest(RuntimeException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
