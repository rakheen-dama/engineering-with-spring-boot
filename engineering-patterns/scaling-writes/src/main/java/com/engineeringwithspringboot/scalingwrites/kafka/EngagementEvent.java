package com.engineeringwithspringboot.scalingwrites.kafka;

/**
 * A like or a view, as it travels through Kafka. The wire format is deliberately tiny and
 * readable in a console consumer: {@code L:42} is a like on post 42, {@code V:42} a view.
 */
public record EngagementEvent(Type type, long postId) {

    public enum Type { LIKE, VIEW }

    public static EngagementEvent like(long postId) {
        return new EngagementEvent(Type.LIKE, postId);
    }

    public static EngagementEvent view(long postId) {
        return new EngagementEvent(Type.VIEW, postId);
    }

    public String encode() {
        return (type == Type.LIKE ? "L:" : "V:") + postId;
    }

    public static EngagementEvent decode(String value) {
        var type = switch (value.charAt(0)) {
            case 'L' -> Type.LIKE;
            case 'V' -> Type.VIEW;
            default -> throw new IllegalArgumentException("Not an engagement event: " + value);
        };
        return new EngagementEvent(type, Long.parseLong(value.substring(2)));
    }
}
