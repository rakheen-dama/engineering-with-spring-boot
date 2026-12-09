package com.engineeringwithspringboot.temporal.dispatch;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class DispatchActivitiesImpl implements DispatchActivities {

    private final JdbcClient jdbc;

    DispatchActivitiesImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void offer(String rideId, String city, String driverId) {
        jdbc.sql("INSERT INTO offers (ride_id, driver_id, city) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(rideId, driverId, city).update();
    }

    @Override
    public void assign(String rideId, String driverId) {
        jdbc.sql("INSERT INTO rides (ride_id, status, driver_id) VALUES (?, 'ASSIGNED', ?) ON CONFLICT DO NOTHING")
                .params(rideId, driverId).update();
    }

    @Override
    public void noDriver(String rideId) {
        jdbc.sql("INSERT INTO rides (ride_id, status) VALUES (?, 'NO_DRIVER') ON CONFLICT DO NOTHING").param(rideId).update();
    }
}
