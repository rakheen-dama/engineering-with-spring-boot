-- leaderboard-service's own copy of what it needs of every activity. The boards in Redis can always be computed from
-- it again.
CREATE TABLE efforts (
    activity_id uuid        NOT NULL,        -- made on a phone: only together with the athlete does it name an activity
    athlete_id  text        NOT NULL,
    country     text        NOT NULL,
    type        text        NOT NULL,
    ended_at    timestamptz NOT NULL,
    day         date        NOT NULL,        -- the UTC day it ended on: the day it counts for
    metres      int         NOT NULL,
    counts      boolean     NOT NULL,        -- false once the activity is deleted
    version     bigint      NOT NULL,        -- activity-service's; an older or equal one changes nothing
    PRIMARY KEY (athlete_id, activity_id)
);

-- "How far did this athlete run (in all, on this day)" reads this index only.
CREATE INDEX efforts_of_athlete ON efforts (athlete_id, type, day) INCLUDE (metres, country) WHERE counts;

-- Episode 11, nightly ❌: totals as of the last run of the job.
CREATE TABLE nightly_totals (
    type       text   NOT NULL,
    region     text   NOT NULL,
    athlete_id text   NOT NULL,
    metres     bigint NOT NULL,
    PRIMARY KEY (type, region, athlete_id)
);
CREATE INDEX nightly_totals_top ON nightly_totals (type, region, metres DESC, athlete_id COLLATE "C" DESC);
