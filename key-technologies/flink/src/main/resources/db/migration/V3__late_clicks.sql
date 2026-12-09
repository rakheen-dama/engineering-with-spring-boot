-- Episode 4: clicks that arrived after their window was final. Kept for an offline correction pass,
-- instead of being dropped without a trace.
create table late_clicks (
    run_id     text        not null,
    click_id   text        not null,
    user_id    text        not null,
    event_time timestamptz not null,
    primary key (run_id, click_id)
);
