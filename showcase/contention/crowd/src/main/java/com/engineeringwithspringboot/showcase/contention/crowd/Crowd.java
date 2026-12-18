package com.engineeringwithspringboot.showcase.contention.crowd;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Plays a run: one virtual thread per buyer, all let go by one latch, each with a name of its own (a new one every
 * run, so the limit of four starts from zero). A browser couldn't do this: it opens about six connections per host.
 */
@Component
class Crowd {

    private static final Logger log = LoggerFactory.getLogger(Crowd.class);
    private static final int KEPT = 20;

    record Event(long id, String name) {
    }

    record Seat(String label, String state) {
    }

    record EventPage(Event event, List<Seat> seats) {
    }

    record Ticket(UUID id) {
    }

    record Order(UUID id, List<String> seats, int standing, List<Ticket> tickets) {
    }

    /** The answer to a hold or a payment: an order, or a problem with a code. */
    record Answer(Order order, String code, String detail) {
    }

    private record Ask(String buyer, Map<String, Object> hold) {
    }

    private final RestClient app;
    private final Map<UUID, Run> runs = new LinkedHashMap<>();

    Crowd(RestClient.Builder builder, HttpClientSettings settings, @Value("${crowd.app-url}") String appUrl) {
        this.app = builder.baseUrl(appUrl)
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                        .withExecutor(Executors.newVirtualThreadPerTaskExecutor())
                        .withHttpClientCustomizer(http -> http.version(HttpClient.Version.HTTP_1_1))
                        .build(settings))
                .build();
    }

    synchronized Run start(NewRun what) {
        if (runs.values().stream().anyMatch(run -> !run.done())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "a run is in progress; wait for it to finish");
        }
        var run = new Run(what);
        var asks = asks(what, "crowd-" + run.id.toString().substring(0, 6) + "-");
        runs.put(run.id, run);
        if (runs.size() > KEPT) {
            runs.remove(runs.keySet().iterator().next());
        }
        Thread.ofVirtual().name("run-" + run.id).start(() -> play(run, what, asks));
        return run;
    }

    synchronized Run run(UUID id) {
        var run = runs.get(id);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id);
        }
        return run;
    }

    private void play(Run run, NewRun what, List<Ask> asks) {
        try (var buyers = Executors.newVirtualThreadPerTaskExecutor()) {
            var doors = new CountDownLatch(1);
            for (var ask : asks) {
                buyers.submit(() -> {
                    doors.await();
                    run.told(buy(what, ask));
                    return null;
                });
            }
            doors.countDown();
        } finally {
            run.finished();
        }
        var view = run.view();
        log.info("run {} ({}, event {}): {} buyers were told {}; {} paid", run.id, what.scenario(), what.eventId(),
                what.buyers(), view.told(), view.paid());
    }

    /** What each buyer will ask for, decided before the doors open. */
    private List<Ask> asks(NewRun what, String prefix) {
        IntFunction<Map<String, Object>> hold = switch (what.scenario()) {
            case "same-seat" -> i -> Map.of("seats", List.of(what.seat()));
            case "whole-event" -> {
                var seats = seats(what, 1);
                yield i -> Map.of("seats", List.of(seats.get(ThreadLocalRandom.current().nextInt(seats.size()))));
            }
            case "groups" -> i -> Map.of("bestAvailable", what.quantity());
            case "standing-rush" -> i -> Map.of("standing", what.quantity());
            default -> {
                var seats = seats(what, what.buyers());
                yield i -> Map.of("seats", List.of(seats.get(i)));
            }
        };
        var asks = new ArrayList<Ask>();
        for (int i = 0; i < what.buyers(); i++) {
            asks.add(new Ask(what.scenario().equals("many-tabs") ? what.customer() : prefix + (i + 1), hold.apply(i)));
        }
        return asks;
    }

    /** The event's seats: all of them for whole-event (taken ones too, people try), free ones for many-tabs. */
    private List<String> seats(NewRun what, int needed) {
        EventPage page;
        try {
            page = app.get().uri("/api/events/{id}", what.eventId()).retrieve().body(EventPage.class);
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "can't read event " + what.eventId() + " from the app");
        }
        var seats = page.seats().stream()
                .filter(seat -> what.scenario().equals("whole-event") || seat.state().equals("available"))
                .map(Seat::label).toList();
        if (seats.size() < needed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "the event has %d free seats, this run needs %d".formatted(seats.size(), needed));
        }
        return seats;
    }

    private Run.Buyer buy(NewRun what, Ask ask) {
        var held = new LinkedHashMap<String, Object>(ask.hold());
        held.put("buyer", ask.buyer());
        try {
            var answer = post("/api/events/{id}/holds", what.eventId(), held);
            var order = answer.order();
            if (order == null) {
                return new Run.Buyer(ask.buyer(), told(answer), List.of(), 0, null, null, 0, answer.detail());
            }
            if (!what.pay()) {
                return new Run.Buyer(ask.buyer(), "held", order.seats(), order.standing(), order.id(), null, 0, null);
            }
            var paid = post("/api/orders/{id}/pay", order.id(), Map.of("buyer", ask.buyer()));
            return new Run.Buyer(ask.buyer(), "held", order.seats(), order.standing(), order.id(), paid.order() != null,
                    paid.order() == null ? 0 : paid.order().tickets().size(), paid.detail());
        } catch (RestClientException e) {
            log.warn("buyer {} got no answer: {}", ask.buyer(), e.getMostSpecificCause().toString());
            return new Run.Buyer(ask.buyer(), "error", List.of(), 0, null, null, 0, "no answer from the app");
        }
    }

    private static String told(Answer answer) {
        return switch (answer.code() == null ? "" : answer.code()) {
            case "seat-taken" -> "taken";
            case "sold-out", "limit-reached" -> answer.code();
            default -> "error";
        };
    }

    /** The path is a template, so the client's metrics have one series per path and not one per order. */
    private Answer post(String path, Object id, Map<String, Object> body) {
        return app.post().uri(path, id).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON).body(body)
                .retrieve().onStatus(status -> true, (request, response) -> { })     // a refusal is an answer
                .body(Answer.class);
    }
}
