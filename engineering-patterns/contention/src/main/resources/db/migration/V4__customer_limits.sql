-- Episode 6: "max 4 tickets per customer".
create index bookings_event_user_idx on bookings (event_id, user_id);

-- One row per (event, customer): gives the cross-row rule a single row to collide on.
create table customer_ticket_counts
(
    event_id bigint not null references events (id),
    user_id  text   not null,
    tickets  int    not null check (tickets >= 0),
    primary key (event_id, user_id)
);
