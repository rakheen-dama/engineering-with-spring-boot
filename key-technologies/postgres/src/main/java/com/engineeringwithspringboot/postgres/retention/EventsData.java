package com.engineeringwithspringboot.postgres.retention;

import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Six months of events, January to June 2026 (UTC), exactly 20,000 a month, in both tables. */
@Component
public class EventsData implements ApplicationRunner {

    public static final YearMonth FIRST = YearMonth.of(2026, 1);
    public static final int MONTHS = 6;
    public static final int PER_MONTH = 20_000;

    private final JdbcClient jdbc;

    EventsData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The first instant of the month, in UTC: partition bounds and retention cut-offs. */
    public static OffsetDateTime start(YearMonth month) {
        return month.atDay(1).atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    public static String partition(YearMonth month) {
        return "events_%d_%02d".formatted(month.getYear(), month.getMonthValue());
    }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.sql("SELECT count(*) FROM events_single").query(Long.class).single() == 0) reset();
    }

    @Transactional
    public void reset() {
        jdbc.sql("TRUNCATE events_single").update();
        for (int i = 0; i < MONTHS; i++) {
            var month = FIRST.plusMonths(i);
            // Partitions do not inherit storage parameters: autovacuum is off here too, as for events_single.
            jdbc.sql("""
                    CREATE TABLE IF NOT EXISTS %s PARTITION OF events_partitioned
                    FOR VALUES FROM ('%s') TO ('%s') WITH (autovacuum_enabled = false)
                    """
                    .formatted(partition(month), start(month), start(month.plusMonths(1)))).update();
        }
        jdbc.sql("TRUNCATE events_partitioned").update();
        jdbc.sql("""
                INSERT INTO events_single (id, created_at, payload)
                SELECT n, month.first + (n % :perMonth) * (month.next - month.first) / :perMonth,
                       'page_view user=' || n % 5000 || ' path=/posts/' || n % 997 || ' agent=Mozilla/5.0 (Macintosh)'
                FROM generate_series(0, :months * :perMonth - 1) AS n,
                     LATERAL (SELECT make_timestamptz(2026, 1 + n / :perMonth, 1, 0, 0, 0, 'UTC') AS first,
                                     make_timestamptz(2026, 2 + n / :perMonth, 1, 0, 0, 0, 'UTC') AS next) AS month
                """).param("months", MONTHS).param("perMonth", PER_MONTH).update();
        jdbc.sql("INSERT INTO events_partitioned SELECT * FROM events_single").update();
    }
}
