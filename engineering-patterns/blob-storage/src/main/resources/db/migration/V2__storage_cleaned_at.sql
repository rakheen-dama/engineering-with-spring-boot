-- A FAILED upload can still have an object under its key: the app died (or the delete
-- failed) right after failing the record, or the client uploaded again with a URL that had
-- not expired yet. Once the URL has expired nothing can write to the key any more, so the
-- reconciliation sweep deletes whatever is there and records when it did.
ALTER TABLE files ADD COLUMN storage_cleaned_at TIMESTAMPTZ;

CREATE INDEX idx_files_failed_not_cleaned ON files (created_at)
    WHERE status = 'FAILED' AND storage_cleaned_at IS NULL;
