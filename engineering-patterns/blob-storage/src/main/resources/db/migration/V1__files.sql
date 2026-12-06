CREATE TABLE files (
    id           UUID PRIMARY KEY,
    user_id      VARCHAR(255) NOT NULL,
    file_name    VARCHAR(255) NOT NULL,
    content_type VARCHAR(100) NOT NULL,
    size_bytes   BIGINT       NOT NULL DEFAULT 0,
    storage_key  VARCHAR(500) NOT NULL,
    status       VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    checksum     VARCHAR(64),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_files_user_id ON files (user_id);
CREATE INDEX idx_files_status ON files (status);
CREATE UNIQUE INDEX idx_files_storage_key ON files (storage_key);
