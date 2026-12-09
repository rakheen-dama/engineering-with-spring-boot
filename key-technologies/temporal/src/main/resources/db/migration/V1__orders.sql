-- Episode 1: what each activity did, so the test can compare the app's side effects with the history.
CREATE TABLE order_steps (
    id         BIGSERIAL PRIMARY KEY,
    order_id   TEXT        NOT NULL,
    step       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX order_steps_order ON order_steps (order_id);
