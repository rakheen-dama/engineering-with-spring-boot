package com.engineeringwithspringboot.strava.activity.publish;

import com.engineeringwithspringboot.strava.activity.domain.ActivityEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Episode 10's ❌ option: save the activity, then tell leaderboard-service. Two systems are written one after the
 * other, and nothing remembers the second write if it fails: the activity is saved and never counted.
 */
public class DirectPublisher implements Publisher {

    private static final Logger log = LoggerFactory.getLogger(DirectPublisher.class);

    private final RestClient leaderboard;

    public DirectPublisher(RestClient leaderboard) {
        this.leaderboard = leaderboard;
    }

    @Override
    public void changed(JdbcClient db, ActivityEvent event) {
    }

    @Override
    public void committed(ActivityEvent event) {
        try {
            leaderboard.post().uri("/internal/activities").body(event).retrieve().toBodilessEntity();
        } catch (RestClientException e) {
            log.warn("leaderboard-service did not take activity {}: {}", event.activityId(), e.toString());
        }
    }
}
