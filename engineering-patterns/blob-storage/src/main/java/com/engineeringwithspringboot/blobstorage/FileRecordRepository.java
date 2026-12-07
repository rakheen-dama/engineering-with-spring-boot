package com.engineeringwithspringboot.blobstorage;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface FileRecordRepository extends JpaRepository<FileRecord, UUID> {

    Optional<FileRecord> findByStorageKey(String storageKey);

    List<FileRecord> findByStatusAndCreatedAtBefore(FileStatus status, Instant before);

    // Both transitions only fire from PENDING. If the client's completion and the
    // reconciliation sweep race, the second writer updates 0 rows instead of
    // overwriting the first writer's result.
    @Transactional
    @Modifying
    @Query(value = """
            UPDATE files SET status = 'COMPLETED', size_bytes = :size, updated_at = now()
            WHERE id = :id AND status = 'PENDING'
            """, nativeQuery = true)
    int markCompleted(UUID id, long size);

    @Transactional
    @Modifying
    @Query(value = """
            UPDATE files SET status = 'FAILED', updated_at = now()
            WHERE id = :id AND status = 'PENDING'
            """, nativeQuery = true)
    int markFailed(UUID id);

    // FAILED records whose storage key may still hold an object (see V2 migration).
    @Query(value = """
            SELECT * FROM files
            WHERE status = 'FAILED' AND storage_cleaned_at IS NULL AND created_at < :before
            """, nativeQuery = true)
    List<FileRecord> findFailedNotCleanedBefore(Instant before);

    @Transactional
    @Modifying
    @Query(value = "UPDATE files SET storage_cleaned_at = now() WHERE id = :id", nativeQuery = true)
    int markCleaned(UUID id);

    // A late write landed on a cleaned key: the sweep must look at it again.
    @Transactional
    @Modifying
    @Query(value = "UPDATE files SET storage_cleaned_at = NULL WHERE id = :id", nativeQuery = true)
    int markNotCleaned(UUID id);
}
