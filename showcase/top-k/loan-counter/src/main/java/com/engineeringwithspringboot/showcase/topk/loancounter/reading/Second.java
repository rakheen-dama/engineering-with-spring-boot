package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.CopyPart;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Unreadable;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoanRecords.NotReadable;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoanRecords.Readable;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

/** What was read since the last flush, in memory only: per partition, the loans of every copy, summed. */
final class Second {

    private record Copy(String requestKey, String copy) {
    }

    private final LoanRecords reader;
    private final NetworkTime time;
    private final Map<Integer, Map<Copy, CopyPart>> copies = new HashMap<>();
    private final Map<Integer, List<Unreadable>> unreadable = new HashMap<>();
    private int records;

    Second(LoanRecords reader, NetworkTime time) {
        this.reader = reader;
        this.time = time;
    }

    void add(ConsumerRecords<String, String> polled) {
        polled.forEach(this::add);
    }

    private void add(ConsumerRecord<String, String> record) {
        records++;
        switch (reader.read(record)) {
            case Readable it -> copies.computeIfAbsent(record.partition(), p -> new LinkedHashMap<>())
                    .computeIfAbsent(new Copy(it.requestKey(), it.copy()), of -> new CopyPart(record.partition(), it.requestKey(), it.copy(),
                            it.loan().receivedAt(), record.offset()))
                    .add(record.offset(), it.loan(), it.first(), time);
            case NotReadable it -> unreadable.computeIfAbsent(record.partition(), p -> new ArrayList<>()).add(it.record());
        }
    }

    int records() {
        return records;
    }

    /** In the order in which they were first seen. */
    Collection<CopyPart> copies(Collection<Integer> partitions) {
        var some = new ArrayList<CopyPart>();
        partitions.forEach(partition -> some.addAll(copies.getOrDefault(partition, Map.of()).values()));
        return some;
    }

    Collection<Unreadable> unreadable(Collection<Integer> partitions) {
        var some = new ArrayList<Unreadable>();
        partitions.forEach(partition -> some.addAll(unreadable.getOrDefault(partition, List.of())));
        return some;
    }

    void forget() {
        copies.clear();
        unreadable.clear();
        records = 0;
    }
}
