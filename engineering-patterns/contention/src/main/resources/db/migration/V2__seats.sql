-- Episode 3+: one row per seat, so the database can tell "a seat" from "seat A15".
create table seats
(
    id             bigint generated always as identity primary key,
    event_id       bigint not null references events (id),
    row_label      text   not null,
    seat_number    int    not null,
    status         text   not null default 'available' check (status in ('available', 'sold')),
    user_id        text,
    -- Episode 7: a hold stored as data (a lease), not as a database lock.
    reserved_by    text,
    reserved_until timestamptz,
    unique (event_id, row_label, seat_number)
);

alter table bookings add column seat_id bigint references seats (id);
create index bookings_seat_id_idx on bookings (seat_id);
