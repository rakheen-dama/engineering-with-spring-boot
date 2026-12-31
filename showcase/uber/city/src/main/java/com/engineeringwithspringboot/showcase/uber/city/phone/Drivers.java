package com.engineeringwithspringboot.showcase.uber.city.phone;

import com.engineeringwithspringboot.showcase.uber.city.CityProperties;
import com.engineeringwithspringboot.showcase.uber.city.kerbline.Answer;
import com.engineeringwithspringboot.showcase.uber.city.kerbline.Kerbline;
import com.engineeringwithspringboot.showcase.uber.city.map.Place;
import com.engineeringwithspringboot.showcase.uber.city.support.InvalidInput;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The city's own drivers, sim-0 to sim-199, and who of them is on the road. */
@Component
public class Drivers {

    private static final Logger log = LoggerFactory.getLogger(Drivers.class);
    static final int ALL = 200;
    private static final long WAITS = Duration.ofSeconds(4).toNanos();
    private static final int AT_ONCE = 30;                           // introducing themselves: Kerbline has others to serve
    private static final List<String> CARS = List.of("Grey Toyota Corolla", "White Hyundai i20", "Silver VW Polo", "Blue Ford Fiesta",
            "Black Kia Picanto", "Red Suzuki Swift", "White Nissan Almera");

    /** @param silent of those on duty */
    public record OnTheRoad(int onDuty, int silent, int onRide) {
    }

    private final Kerbline kerbline;
    private final Map<String, Driver> drivers = new ConcurrentHashMap<>();
    private final ExecutorService lives = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<String> noDrivers = ConcurrentHashMap.newKeySet();
    private final Semaphore introductions = new Semaphore(AT_ONCE);

    Drivers(Kerbline kerbline) {
        this.kerbline = kerbline;
    }

    public static List<String> ids() {
        return IntStream.range(0, ALL).mapToObj(Drivers::id).toList();
    }

    /** Kerbline knows this one as a rider, for good: they stay at home, and their number isn't used. */
    public void isNoDriver(String id, Answer refusal) {
        if (noDrivers.add(id)) {
            log.warn("{} can't be a driver ({}) and stays at home", id, refusal);
        }
    }

    /** Puts them on the road, and waits until all are on duty, or 4 s. */
    public void send(int count, Place around, double radius, int silentPercent, Duration ride) {
        var sent = new ArrayList<Driver>();
        synchronized (this) {
            var free = IntStream.range(0, ALL).filter(this::free).limit(count).toArray();
            if (free.length < count) {
                throw new InvalidInput("count", "must be at most the " + free.length + " drivers who are free");
            }
            int silent = count * silentPercent / 100;
            for (int i = 0; i < count; i++) {
                int number = free[i];
                var kind = new Driver.Kind(id(number), "Sim " + number, CARS.get(number % CARS.size()), "SIM %03d".formatted(number),
                        i < silent, ride);
                var driver = new Driver(kind, new Wheels(around, radius, ThreadLocalRandom.current()), kerbline, introductions,
                        refusal -> isNoDriver(kind.id(), refusal));
                drivers.put(kind.id(), driver);
                sent.add(driver);
            }
        }
        sent.forEach(driver -> lives.submit(() -> live(driver)));
        await(sent, driver -> driver.onDuty() || driver.home());
    }

    private void live(Driver driver) {
        driver.run();
        drivers.values().remove(driver);                             // unless somebody else has the number already
    }

    /** They go off duty; who is on a ride finishes it first. Waits for the others, 4 s at most. */
    public void sendHome() {
        var all = List.copyOf(drivers.values());
        all.forEach(Driver::goHome);
        await(all, driver -> driver.home() || driver.onRide());
    }

    /** The driver's phone has a push, if this is one of ours. */
    public void look(String driverId) {
        var driver = drivers.get(driverId);
        if (driver != null) {
            driver.look();
        }
    }

    public OnTheRoad onTheRoad() {
        return new OnTheRoad(count(Driver::onDuty), count(driver -> driver.onDuty() && driver.silent()), count(Driver::onRide));
    }

    private int count(Predicate<Driver> which) {
        return (int) drivers.values().stream().filter(which).count();
    }

    private boolean free(int number) {
        var driver = drivers.get(id(number));
        return !noDrivers.contains(id(number)) && (driver == null || driver.home());
    }

    private static String id(int number) {
        return "sim-" + number;
    }

    private static void await(List<Driver> all, Predicate<Driver> settled) {
        long end = System.nanoTime() + WAITS;
        try {
            while (!all.stream().allMatch(settled) && System.nanoTime() < end) {
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @PreDestroy
    void close() {
        lives.shutdownNow();
    }
}
