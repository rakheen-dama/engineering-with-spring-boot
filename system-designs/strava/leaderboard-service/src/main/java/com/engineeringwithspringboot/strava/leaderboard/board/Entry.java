package com.engineeringwithspringboot.strava.leaderboard.board;

/** An athlete's place on a board: the metres they did. */
public record Entry(String athleteId, long metres) {
}
