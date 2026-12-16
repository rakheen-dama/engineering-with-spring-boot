package com.engineeringwithspringboot.youtube.video.progress;

import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * ❌ Every report is a Postgres upsert. A viewer reports every few seconds for as long as they watch: the database
 * writes (and logs) a row each time, almost all of them overwritten seconds later.
 */
@Component
@ConditionalOnProperty(name = "video.progress.store", havingValue = "per-report")
class PerReportStore implements ProgressStore {

    private final ProgressTable table;

    PerReportStore(ProgressTable table) {
        this.table = table;
    }

    @Override
    public boolean report(String viewer, UUID video, Position report) {
        return table.write(viewer, video, report);
    }

    @Override
    public Optional<Position> read(String viewer, UUID video) {
        return table.read(viewer, video);
    }
}
