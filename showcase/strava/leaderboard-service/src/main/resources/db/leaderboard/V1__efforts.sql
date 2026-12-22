-- leaderboard-service's own copy of what it needs of every activity. The boards in Redis can always be computed from it
-- again: a board is the sum of metres where counts.
CREATE TABLE efforts (
    athlete_id  text        NOT NULL,
    activity_id uuid        NOT NULL,        -- made on a phone: it names an activity only together with the athlete
    country     text        NOT NULL,        -- the athlete's at that change
    type        text        NOT NULL,
    ended_at    timestamptz NOT NULL,
    day         date        NOT NULL,        -- the UTC day it ended on: the day it counts for
    metres      bigint      NOT NULL,
    counts      boolean     NOT NULL,        -- false once the activity is deleted
    version     bigint      NOT NULL,        -- activity-service's; an older or equal one changes nothing
    PRIMARY KEY (athlete_id, activity_id)
);

-- "How far did this athlete go (in all, on this day)" reads this index only.
CREATE INDEX efforts_of_athlete ON efforts (athlete_id, type, day) INCLUDE (metres, country) WHERE counts;
