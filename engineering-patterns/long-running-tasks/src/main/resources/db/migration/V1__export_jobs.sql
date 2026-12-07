-- One row per export job. Postgres is the source of truth for a job; Redis (episodes 2-7) and
-- Kafka (episode 8) only carry its id to a worker.
create table export_jobs (
    id              bigserial   primary key,
    strategy        text        not null,
    account_id      bigint      not null,
    pages           int         not null,
    page_millis     int         not null,
    queue           text        not null,
    idempotency_key text,
    status          text        not null check (status in ('PENDING', 'PROCESSING', 'COMPLETED', 'DEAD')),
    -- Counted when a worker claims the job, not when it fails: a worker that dies never reports.
    attempts        int         not null default 0,
    created_at      timestamptz not null default now(),
    -- Set once the id is on the queue. A PENDING job without it is what the sweeper looks for.
    enqueued_at     timestamptz,
    started_at      timestamptz,
    completed_at    timestamptz,
    result          text
);

-- Episode 5: one job per idempotency key.
create unique index export_jobs_idempotency_key
    on export_jobs (strategy, idempotency_key) where idempotency_key is not null;

-- Episode 2: the sweeper's question, "which accepted jobs never reached the queue?".
create index export_jobs_not_enqueued
    on export_jobs (strategy, created_at) where status = 'PENDING' and enqueued_at is null;

create index export_jobs_account on export_jobs (account_id);

-- The "email" that says an export is ready: the side effect a duplicate job repeats.
create table notifications (
    id         bigserial   primary key,
    job_id     bigint      not null references export_jobs (id),
    account_id bigint      not null,
    message    text        not null,
    sent_at    timestamptz not null default now()
);

create index notifications_account on notifications (account_id);
