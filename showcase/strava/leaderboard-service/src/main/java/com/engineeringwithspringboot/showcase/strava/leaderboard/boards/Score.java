package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

/** An athlete's metres on a board. 0: not on it. */
public record Score(Board board, String athleteId, long metres) {
}
