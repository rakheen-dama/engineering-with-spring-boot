package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** When loans that aren't in the counts can have been lent: from {@code loanedFrom} until before {@code loanedTo}. */
public record Missing(Instant loanedFrom, Instant loanedTo) {

    /** What this shard's gaps and everything set aside leave open. */
    public static List<Missing> all(JdbcClient db) {
        return db.sql("""
                SELECT DISTINCT loaned_from, loaned_to FROM gaps UNION SELECT loaned_from, loaned_to FROM set_aside""")
                .query((row, n) -> new Missing(Sql.instant(row, "loaned_from"), Sql.instant(row, "loaned_to"))).list();
    }

    /** Whether a window from {@code start} until before {@code end} is incomplete for it (contracts/counting.md, "Status"). */
    public boolean touches(Instant start, Instant end) {
        return loanedFrom.isBefore(end) && loanedTo.isAfter(start);
    }
}
