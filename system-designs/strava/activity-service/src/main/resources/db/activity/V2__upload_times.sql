-- When something came in, by the server's clock, so that uploads nobody went on with can be told from those still under way
-- (UploadSweep). An activity's own started_at is the phone's: it can be months old when the server first hears of it.
ALTER TABLE upload_chunks ADD COLUMN received_at timestamptz NOT NULL DEFAULT now();
ALTER TABLE activities ADD COLUMN received_at timestamptz NOT NULL DEFAULT now();
