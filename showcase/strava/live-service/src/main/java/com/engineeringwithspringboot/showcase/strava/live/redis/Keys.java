package com.engineeringwithspringboot.showcase.strava.live.redis;

/** Every key of this service in Redis (contracts/redis.md). Its user may touch no others. */
public final class Keys {

    public static final String COPIED = "live:friends-copied";
    public static final String COPYING = "live:friends-copying";

    private Keys() {
    }

    public static String session(String athlete) {
        return "live:session:" + athlete;
    }

    public static String points(String athlete) {
        return "live:points:" + athlete;
    }

    public static String friends(String athlete) {
        return "live:friends:" + athlete;
    }
}
