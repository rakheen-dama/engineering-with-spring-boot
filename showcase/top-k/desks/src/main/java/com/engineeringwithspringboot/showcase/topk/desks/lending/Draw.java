package com.engineeringwithspringboot.showcase.topk.desks.lending;

import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Loan;
import com.engineeringwithspringboot.showcase.topk.desks.books.Reach;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Component;

/** Who borrows what, where and when: by chance. */
@OnlyInTheDemo
@Component
class Draw {

    private final Titles titles;

    Draw(Titles titles) {
        this.titles = titles;
    }

    /** This many loans from a moment on and before another, spread over all desks, each desk's in the order of their times. */
    Map<String, List<Loan>> loans(int count, Instant from, Instant to) {
        var random = ThreadLocalRandom.current();
        long span = Math.max(1, Duration.between(from, to).toMillis());
        return IntStream.range(0, count)
                .mapToObj(i -> new Loan(titles.any(random), Instant.ofEpochMilli(from.toEpochMilli() + random.nextLong(span))))
                .sorted(Comparator.comparing(Loan::loanedAt))
                .collect(Collectors.groupingBy(loan -> Reach.DESKS.get(random.nextInt(Reach.DESKS.size()))));
    }
}
