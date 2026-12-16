package com.engineeringwithspringboot.youtube.video.progress;

/**
 * A position report: where a viewer is ({@code positionSeconds}), in which viewing ({@code session}, issued by the
 * server when they press play) and in what order within it ({@code seq}, counted by the player).
 */
public record Position(long session, long seq, double positionSeconds) {
}
