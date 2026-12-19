-- When a chunk came in, so that uploads nobody went on with can be told from those still under way (UploadSweep).
ALTER TABLE upload_chunks ADD COLUMN received_at timestamptz NOT NULL DEFAULT now();
