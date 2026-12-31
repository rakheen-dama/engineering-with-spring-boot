package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoansTopic;
import java.util.List;
import java.util.Map;
import org.apache.kafka.common.IsolationLevel;

/** Where Kafka's partitions end, asked after the positions were read. */
record Ends(Map<Integer, Long> all, Map<Integer, Long> readable) {

    /** In this order: what lies beyond the readable end a moment later is behind an open transaction, and not just new. */
    static Ends of(LoansTopic loans, List<Integer> partitions) {
        var all = loans.ends(partitions, IsolationLevel.READ_UNCOMMITTED);
        return new Ends(all, loans.ends(partitions, IsolationLevel.READ_COMMITTED));
    }

    /** About: commit markers count. */
    long waiting(Position position) {
        return Math.max(0, all.get(position.partition()) - position.nextOffset());
    }

    boolean held(Position position) {
        return waiting(position) > 0 && readable.get(position.partition()) == position.nextOffset();
    }
}
