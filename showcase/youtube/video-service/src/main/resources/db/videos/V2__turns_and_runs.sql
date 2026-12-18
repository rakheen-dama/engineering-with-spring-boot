--   attempted_at  when the sweep last asked storage about this clip; who was asked about longest ago is next
--   runs          Temporal's id of every run that was told to process this clip, each once
ALTER TABLE clips
    ADD COLUMN attempted_at timestamptz,
    ADD COLUMN runs         text[] NOT NULL DEFAULT '{}';
