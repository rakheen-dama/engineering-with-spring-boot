create table events
(
    id              bigint generated always as identity primary key,
    name            text not null,
    capacity        int  not null check (capacity > 0),
    -- Intentionally NO "check (available_seats >= 0)" here.
    -- A database constraint is one of the fixes we add later, on camera.
    available_seats int  not null
);

create table bookings
(
    id         bigint generated always as identity primary key,
    event_id   bigint      not null references events (id),
    user_id    text        not null,
    created_at timestamptz not null
);

create index bookings_event_id_idx on bookings (event_id);
