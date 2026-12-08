-- A chat room. last_seq is the room's message counter (episode 2 onwards): the insert that bumps
-- it holds the room's row lock until it commits, so within a room seq order = commit order.
create table rooms (
    id       bigint primary key,
    last_seq bigint not null default 0
);

-- Postgres is the source of truth: every transport only tells a client what is already here.
create table messages (
    id         bigserial   primary key,       -- global; poll-naive uses it as the client's cursor
    room_id    bigint      not null,
    seq        bigint,                        -- per room, gapless; null for poll-naive messages
    author     text        not null,
    body       text        not null,
    created_at timestamptz not null default now()
);

create unique index messages_room_seq on messages (room_id, seq) where seq is not null;
create index messages_room_id on messages (room_id, id);
