package com.engineeringwithspringboot.showcase.uber.matching.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Whom a batch looks at before it chooses. */
class PairsTest {

    private final List<Candidate> street = IntStream.range(0, 1_500).mapToObj(i -> new Candidate("d" + i, i + 1)).toList();
    private final ConcurrentLinkedQueue<Integer> limits = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Integer> asked = new ConcurrentLinkedQueue<>();

    @Test
    void whoIsTakenPassedOverOrJustChosenIsNot() {
        var pairs = new Pairs(this::nearby, ids -> Set.of("d0"));
        assertThat(pairs.choose(List.of(rider("d1", "d2")), List.of("d3"))).containsExactly("d4");
    }

    /** The nearest 600 are on rides, and nobody has told location-service yet: it looks further until there is one for everybody. */
    @Test
    void itLooksFurtherUntilThereIsOneForEverybody() {
        var pairs = new Pairs(this::nearby, ids -> {
            asked.add(ids.size());
            return ids.stream().filter(id -> Integer.parseInt(id.substring(1)) < 600).collect(Collectors.toSet());
        });
        var chosen = pairs.choose(IntStream.range(0, 30).mapToObj(i -> rider()).toList(), List.of());
        assertThat(chosen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(IntStream.range(600, 630).mapToObj(i -> "d" + i).toList());
        assertThat(limits).allSatisfy(limit -> assertThat(limit).isLessThanOrEqualTo(1_000));
        assertThat(asked).as("ids in a call").allSatisfy(ids -> assertThat(ids).isBetween(1, 400));
    }

    @Test
    void thereIsAnEndToLooking() {
        var pairs = new Pairs(this::nearby, Set::copyOf);
        assertThat(pairs.choose(List.of(rider(), rider()), List.of())).containsExactly(null, null);
    }

    @Test
    void twentySearchesAtOnceAndOneThatFailsFailsAll() {
        var now = new AtomicInteger();
        var most = new AtomicInteger();
        var pairs = new Pairs((ride, radius, limit) -> {
            most.accumulateAndGet(now.incrementAndGet(), Math::max);
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            } finally {
                now.decrementAndGet();
            }
            return nearby(ride, radius, limit);
        }, ids -> Set.of());
        assertThat(pairs.choose(IntStream.range(0, 100).mapToObj(i -> rider()).toList(), List.of())).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(most.get()).isBetween(2, 20);

        var broken = new Pairs((ride, radius, limit) -> {
            throw new IllegalStateException("can't say");
        }, ids -> Set.of());
        assertThatThrownBy(() -> broken.choose(List.of(rider()), List.of())).hasMessage("can't say");
    }

    private Found nearby(RideRequest ride, int radius, int limit) {
        limits.add(limit);
        return new Found("85bcc223fffffff", 1, 1, street.subList(0, Math.min(limit, street.size())));
    }

    private static Rider rider(String... passedOver) {
        return new Rider(new RideRequest(UUID.randomUUID(), 0, 0, Instant.now()), UUID.randomUUID().toString(), 3_000, List.of(passedOver));
    }
}
