package com.engineeringwithspringboot.showcase.uber.city.people;

import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import com.engineeringwithspringboot.showcase.uber.city.phone.Drivers;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/**
 * What the city does at every start before it is ready, for as long as it takes: it introduces the people, and finishes the rides its
 * own drivers were on (contracts/phone.md, "The city's phones"). The city has forgotten those, and Kerbline hasn't.
 */
@Component
@ConditionalOnProperty("city.demo")
public class Opening {

    private static final Logger log = LoggerFactory.getLogger(Opening.class);
    private static final int AT_ONCE = 20;
    private static final long PAUSE_MILLIS = 1_000;

    private final Kerbline kerbline;
    private final Drivers drivers;
    private final Thread thread = Thread.ofVirtual().name("opening").unstarted(this::untilDone);
    private volatile boolean ready;

    Opening(Kerbline kerbline, Drivers drivers) {
        this.kerbline = kerbline;
        this.drivers = drivers;
    }

    public boolean ready() {
        return ready;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        thread.start();
    }

    @PreDestroy
    void stop() {
        thread.interrupt();
    }

    private void untilDone() {
        var left = new ArrayList<Callable<Boolean>>();
        People.ALL.forEach(person -> left.add(() -> introduced(person)));
        Drivers.ids().forEach(driver -> left.add(() -> free(driver)));
        try (var workers = Executors.newFixedThreadPool(AT_ONCE, Thread.ofVirtual().factory())) {
            while (true) {
                left.removeAll(done(left, workers));
                if (left.isEmpty()) {
                    break;
                }
                Thread.sleep(PAUSE_MILLIS);
            }
            ready = true;
            log.info("the people are introduced, and no ride is left from before");
        } catch (InterruptedException e) {
            // the city stops: the next start does it all again
        } catch (ExecutionException e) {
            log.error("the city can't open", e.getCause());
        }
    }

    private static List<Callable<Boolean>> done(List<Callable<Boolean>> left, ExecutorService workers) throws InterruptedException, ExecutionException {
        var done = new ArrayList<Callable<Boolean>>();
        var answers = workers.invokeAll(left);
        for (int i = 0; i < left.size(); i++) {
            if (answers.get(i).get()) {
                done.add(left.get(i));
            }
        }
        return done;
    }

    private boolean introduced(Person person) {
        var body = new HashMap<String, String>();
        body.put("name", person.name());
        if (person.car() != null) {
            body.put("car", person.car());
            body.put("plate", person.plate());
        }
        var answer = kerbline.say(person.id(), HttpMethod.PUT, "/api/me", body);
        if (answer.refusesThePerson()) {
            log.warn("{} can't be introduced ({}): the city opens without them", person.id(), answer);
            return true;
        }
        return answer.ok();
    }

    /** Whether this driver is on no ride, now; or is no driver, and never will be. */
    private boolean free(String driver) {
        var answer = kerbline.look(driver, "/api/driver");
        if (answer.code().equals("person-unknown")) {
            return true;                                            // never was on the road
        }
        if (answer.refusesThePerson()) {
            drivers.isNoDriver(driver, answer);
            return true;
        }
        if (!answer.ok()) {
            return false;
        }
        var ride = answer.body().path("ride");
        if (!ride.isObject()) {
            return true;
        }
        var address = "/api/rides/" + ride.path("rideId").asString();
        if (ride.path("status").asString().equals("MATCHED")) {
            kerbline.say(driver, HttpMethod.POST, address + "/pickup", null);
        }
        return kerbline.say(driver, HttpMethod.POST, address + "/complete", null).ok();
    }
}
