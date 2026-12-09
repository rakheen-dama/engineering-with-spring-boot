-- Episode 2: a running total per user, overwritten with the latest value the job emits.
create table running_counts (
    run_id text   not null,
    key    text   not null,
    clicks bigint not null,
    primary key (run_id, key)
);
