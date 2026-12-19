package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.domain.ActivityEvent;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 10: how leaderboard-service hears that an activity was saved, edited or deleted. */
public interface Publisher {

    /** Inside the change's database transaction. */
    void changed(JdbcClient db, ActivityEvent event);

    /** After it committed. */
    void committed(ActivityEvent event);
}
