package com.engineeringwithspringboot.blobstorage;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Runs the sweep in the background. A record is only judged once it is older than
// stale-after; that must exceed the upload URL lifetime, otherwise a slow but
// healthy upload could be failed while its client is still sending bytes.
@Component
@ConditionalOnProperty(name = "reconciliation.enabled", havingValue = "true", matchIfMissing = true)
class ReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduler.class);

    private final ReconciliationService reconciliation;
    private final Duration staleAfter;
    private final Duration cleanupAfter;

    ReconciliationScheduler(ReconciliationService reconciliation,
                            @Value("${reconciliation.stale-after}") Duration staleAfter,
                            @Value("${reconciliation.cleanup-after}") Duration cleanupAfter) {
        if (staleAfter.compareTo(FileUploadStrategy.UPLOAD_URL_TTL) <= 0) {
            throw new IllegalStateException("reconciliation.stale-after (" + staleAfter
                    + ") must be longer than the upload URL TTL ("
                    + FileUploadStrategy.UPLOAD_URL_TTL + ")");
        }
        var lastCommit = FileUploadStrategy.UPLOAD_URL_TTL.plus(FileUploadStrategy.MAX_UPLOAD_DURATION);
        if (cleanupAfter.compareTo(lastCommit) <= 0) {
            throw new IllegalStateException("reconciliation.cleanup-after (" + cleanupAfter
                    + ") must be longer than the upload URL TTL plus the longest upload (" + lastCommit + ")");
        }
        this.reconciliation = reconciliation;
        this.staleAfter = staleAfter;
        this.cleanupAfter = cleanupAfter;
    }

    @Scheduled(fixedDelayString = "${reconciliation.interval}",
               initialDelayString = "${reconciliation.interval}")
    void sweep() {
        var result = reconciliation.reconcile(staleAfter, cleanupAfter);
        if (result.inspected() > 0) {
            log.info("Reconciliation: {}", result);
        }
    }
}
