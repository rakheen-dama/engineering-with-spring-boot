-- Results of the click-count jobs. run_id separates runs (and strategies) from each other.
create table window_counts (
    run_id       text        not null,
    key          text        not null,
    window_start timestamptz not null,
    window_end   timestamptz not null,
    clicks       bigint      not null,
    primary key (run_id, key, window_start)
);
